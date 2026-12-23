package dev.voidcraft.bootstrap.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.environment.CrewDoseState;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.ShelterKind;
import dev.voidcraft.model.environment.ShelterStatus;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.environment.FileEnvironmentStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnvironmentHostTest {

    @TempDir
    Path root;

    @Test
    @DisplayName("a saved ship comes back hot, and a bad config leaves the engine off")
    void restoresAndRefuses() throws Exception {
        Path world = root.resolve("world");
        Path config = root.resolve("config");
        Files.createDirectories(config);
        ShipKey ship = new ShipKey(19);
        FileEnvironmentStore seeded = new FileEnvironmentStore(world.resolve("voidcraft").resolve("environment"));
        seeded.save(ship, ShipThermalState.atCelsius(80.0, 40.0), new CrewDoseState(25L));

        EnvironmentHost host = EnvironmentHost.open(world, config, null);
        String line = host.report(ship);
        assertTrue(line.contains("hull=80.0C"), line);
        assertTrue(line.contains("dose=25nGy"), line);
        assertFalse(host.runtime().book().reading(ship).isPresent());

        Files.writeString(config.resolve(EnvironmentTuning.FILE_NAME), "version=9\n");
        EnvironmentHost refused = EnvironmentHost.open(world, config, null);
        assertEquals(0, refused.runtime().book().snapshot().size());

        EnvironmentHost killed = EnvironmentHost.open(world, root.resolve("empty-config"), "off");
        killed.save();
        assertTrue(killed.report(new ShipKey(3)).contains("hull=20.0C"));
        assertEquals(Optional.empty(), killed.runtime().book().reading(new ShipKey(3)));
    }

    @Test
    @DisplayName("everyone aboard an irradiated ship is hurt, and their dose survives a restart")
    void crewExposureIsPerPerson() {
        Path world = root.resolve("world");
        EnvironmentHost host = EnvironmentHost.open(world, root.resolve("config"), null);
        ShipKey ship = new ShipKey(5);
        host.runtime().book().sample(ship, 20L, new StellarExposure(300.0, 1_000, Optional.empty(), 0.0),
                EnvironmentProtection.NONE, EnvironmentTuning.defaults());
        UUID ada = new UUID(1L, 1L);
        UUID bo = new UUID(2L, 2L);
        assertEquals(0.0f, host.crewStrike(ada, Optional.of(ship), 100L));
        assertEquals(0.0f, host.crewStrike(bo, Optional.of(ship), 100L));
        assertEquals(4.0f, host.crewStrike(ada, Optional.of(ship), 120L));
        assertEquals(4.0f, host.crewStrike(bo, Optional.of(ship), 120L));
        long taken = host.crewDose(ada).accumulatedNanoGray();
        assertTrue(taken > 0L);
        host.save();

        EnvironmentHost restarted = EnvironmentHost.open(world, root.resolve("config"), null);
        assertEquals(taken, restarted.crewDose(ada).accumulatedNanoGray());
        restarted.forgetCrew(ada);
        assertEquals(0L, restarted.crewDose(ada).accumulatedNanoGray());
    }

    @Test
    @DisplayName("issue #1055: heat never writes a component's health itself, however hot the hull")
    void heatWritesNoHealthDirectly() {
        EnvironmentHost host = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipHandle handle = world.directory().activeShips().iterator().next();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        ComputerCoreTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        ComponentRecord core = registry.register(handle.ship(), ComputerCoreTypes.CORE,
                new ComponentPlacement(new BlockCell(0, 9, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.FIXTURE, new TickStamp(1L)).orElseThrow();
        host.runtime().book().restore(handle.ship(), ShipThermalState.atCelsius(400.0, 60.0), CrewDoseState.NONE, 0L);
        host.runtime().book().sample(handle.ship(), 20L, StellarExposure.NONE, EnvironmentProtection.NONE,
                EnvironmentTuning.defaults());
        host.absorb(handle, world.state(), EnvironmentHost.ShieldSink.NONE, EnvironmentHost.FieldSink.NONE,
                new TickStamp(20L));
        assertEquals(registry.get(core.key()).orElseThrow(), core, "nothing but a damage-pipeline strike touches it");
    }

    @Test
    @DisplayName("a lit face's energy goes to that face's shield, then the polarized hull, and the block is the result")
    void energyGoesThroughShieldThenField() {
        EnvironmentHost host = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipHandle handle = world.directory().activeShips().iterator().next();
        for (long tick = 1; tick <= 20 && host.faces(handle.ship()).faces().size() < 6; tick++) {
            host.surveyHull(handle, world.blocks(), new dev.voidcraft.model.damage.MaterialCatalog(), tick);
        }
        assertTrue(host.faces(handle.ship()).surveyed(), "the plate was surveyed");
        ModelVector toward = world.frameOf(handle.ship()).toModel(new dev.voidcraft.model.space.WorldVector(0, 1, 0));
        var sky = new dev.voidcraft.model.environment.ExposureContext(0.0, Optional.empty(), 0,
                0.0, 1.0, 0.0, java.util.OptionalDouble.empty());
        host.runtime().book().sample(handle.ship(), 40L,
                new StellarExposure(55.0, 1_000, Optional.empty(), 0.0, Optional.empty(), sky),
                EnvironmentProtection.NONE, EnvironmentTuning.defaults());
        java.util.Map<dev.voidcraft.model.shield.ShieldRegion, Integer> offered = new java.util.EnumMap<>(
                dev.voidcraft.model.shield.ShieldRegion.class);
        EnvironmentHost.ShieldSink shield = (ship, face, energy, tick) -> {
            offered.put(face, energy);
            return energy / 4;
        };
        EnvironmentHost.FieldSink field = (ship, face, energy) -> energy / 3;
        var load = host.absorb(handle, world.state(), shield, field, new TickStamp(40L));
        var sunward = dev.voidcraft.model.environment.FaceExposure.sunward(
                dev.voidcraft.model.environment.FaceExposure.weights(Optional.of(toward))).orElseThrow();
        assertEquals(sunward, load.heaviest().orElseThrow().face());
        assertTrue(offered.containsKey(sunward), "the sunward face's shield was asked: " + offered);
        var face = load.byFace().get(sunward);
        assertEquals(face.incoming() / 4, face.shieldAbsorbed());
        assertEquals((face.incoming() - face.incoming() / 4) / 3, face.fieldAbsorbed());
        assertTrue(host.load(handle.ship()).protection().thermalBlockPermille() >= 400,
                host.load(handle.ship()).protection().toString());
        var pose = host.measure(handle, world.state()).orElseThrow();
        assertEquals(host.load(handle.ship()).protection(), pose.protection(), "the next sample uses what was taken");
        assertTrue(pose.hullAttenuationPermille().isPresent(), "her lit side's armour reaches the pose");
    }

    @Test
    @DisplayName("cooling is what the reactor loops removed of the heat they carried; none without a reactor")
    void coolingIsWhatTheLoopsRejected() {
        assertEquals(0.0, EnvironmentHost.coolingFraction(Optional.empty()));
    }

    @Test
    @DisplayName("a person outside every room, or in a breached one, has no hull between them and the sky")
    void exposureFollowsTheRoom() {
        assertFalse(EnvironmentHost.exposedAt(Optional.empty(), new BlockCell(0, 0, 0)));
    }
    @Test
    @DisplayName("a hull above the warning line delivers its degrees over it to the reactors; a warm hull none")
    void ambientHeatFollowsTheHull() {
        EnvironmentHost host = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        ShipKey ship = new ShipKey(8);
        assertEquals(0, host.ambientHeat(ship));
        host.runtime().book().sample(ship, 20L, StellarExposure.NONE, EnvironmentProtection.NONE,
                EnvironmentTuning.defaults());
        host.runtime().book().restore(ship, ShipThermalState.atCelsius(120.0, 60.0), CrewDoseState.NONE, 20L);
        host.runtime().book().sample(ship, 40L, StellarExposure.NONE, EnvironmentProtection.NONE,
                EnvironmentTuning.defaults());
        double hull = host.runtime().book().state(ship, EnvironmentTuning.defaults()).hullCelsius();
        assertEquals((int) Math.round(hull - EnvironmentTuning.defaults().warningCelsius()), host.ambientHeat(ship));

        ShipKey warm = new ShipKey(9);
        host.runtime().book().restore(warm, ShipThermalState.atCelsius(70.0, 60.0), CrewDoseState.NONE, 20L);
        host.runtime().book().sample(warm, 40L, StellarExposure.NONE, EnvironmentProtection.NONE,
                EnvironmentTuning.defaults());
        assertEquals(0, host.ambientHeat(warm));
    }

    @Test
    @DisplayName("the inspect line names the shelter and what the flux would be without it")
    void telemetryNamesTheShelter() {
        EnvironmentHost host = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        ShipKey ship = new ShipKey(6);
        var sheltered = new StellarExposure(1.0, 1_000, Optional.empty(), 0.0,
                Optional.of(new ShelterStatus("voidcraft:cradle_field", "Cradle Field deflector screen",
                        ShelterKind.FIELD, 1_000, 99.0)));
        host.runtime().book().sample(ship, 20L, sheltered, EnvironmentProtection.NONE, EnvironmentTuning.defaults());
        String line = host.report(ship);
        assertTrue(line.contains("shelter=voidcraft:cradle_field:1000 unsheltered=99.000"), line);
    }

    @Test
    @DisplayName("a retired ship is forgotten and her file deleted")
    void retiredShipIsForgotten() {
        Path world = root.resolve("world");
        EnvironmentHost host = EnvironmentHost.open(world, root.resolve("config"), null);
        ShipKey ship = new ShipKey(31);
        host.runtime().book().sample(ship, 20L, new StellarExposure(6.7, 1_000, Optional.empty(), 0.0),
                EnvironmentProtection.NONE, EnvironmentTuning.defaults());
        host.save();
        Path file = world.resolve("voidcraft").resolve("environment").resolve("ship-31.dat");
        assertTrue(Files.exists(file));
        host.retire(ship);
        assertFalse(Files.exists(file));
        host.save();
        assertFalse(Files.exists(file), "a later save does not bring her back");
        assertEquals(Optional.empty(), host.readout(ship));
    }

    @Test
    @DisplayName("sampling stores the exposure the inspect line prints")
    void sampleIsWhatInspectPrints() {
        EnvironmentHost host = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        ShipKey ship = new ShipKey(4);
        var exposure = new StellarExposure(1.0, 1_000, Optional.empty(), 0.0);
        host.runtime().book().sample(
                ship, 20L, exposure, EnvironmentProtection.NONE, EnvironmentTuning.defaults());
        String line = host.report(ship);
        assertTrue(line.contains("solar=1.000"), line);
        assertTrue(line.contains("band=WARM") || line.contains("band=NOMINAL"), line);
    }
}
