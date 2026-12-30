package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.environment.EnvironmentHost;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.condition.SystemFamily;
import dev.voidcraft.model.environment.EnvironmentLoad;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.environment.FaceExposure;
import dev.voidcraft.model.environment.ThermalBand;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ENV-6 (#1032), rewritten for issue #1055: the sandbox Endeavour flown through the production power, shield, hull
 * field, damage, component and condition systems with the environmental engine wired as the server wires it. Nothing
 * here is a distance threshold: her faces hold or fail by what their emitters recharge against what arrives on them.
 * Sol sits at the world origin, 100,000 m to a world metre, so the star is always toward -X of these points.
 */
class EnvironmentEndeavourIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000e6e6");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final WorldPoint MERCURY_ORBIT = new WorldPoint(579_090.5, 128.0, 0.5);
    // Deep enough that the rate through her lit armour (about 60% stopped) is past the acute line by a margin.
    private static final WorldPoint DIVE = new WorldPoint(60_000.5, 128.0, 0.5);
    private static final WorldPoint EARTH_ORBIT = new WorldPoint(1_495_979.5, 128.0, 0.5);

    @TempDir
    Path root;

    @Test
    @DisplayName("her shields spend charge on the sunlit face; bubble down nothing is worn by a list; a dive collapses "
            + "the face and burns the lit plating; retreat cools her; a restart keeps her heat and dose")
    void shieldedUnshieldedDiveRetreatRestart() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = sandbox(harness);
        ShipKey ship = endeavour(manager);
        harness.environment = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        harness.environmentStars = sol();

        // Bubble up at Mercury's packed orbit: the sunward face pays for it out of its own charge.
        harness.world.moveToDimension(ship, SPACE, MERCURY_ORBIT);
        harness.runUntil(manager, 3_000, () -> false);
        EnvironmentReadout shielded = readout(harness, ship);
        EnvironmentLoad load = harness.environment.load(ship);
        assertTrue(harness.environment.faces(ship).surveyed(), "her faces were surveyed");
        assertEquals(ShieldRegion.STARBOARD, load.heaviest().orElseThrow().face(),
                "the star is to her -X, her starboard: " + harness.environment.report(ship));
        assertTrue(load.byFace().get(ShieldRegion.STARBOARD).shieldAbsorbed() > 0,
                "the starboard face took energy: " + harness.environment.report(ship) + " face "
                        + harness.shields.snapshot(ship).orElseThrow().region(ShieldRegion.STARBOARD));
        assertEquals(null, load.byFace().get(ShieldRegion.PORT), "the face turned away takes nothing");
        assertTrue(shielded.shieldSharePermille() > 0, shielded.toString());
        assertEquals(java.util.Set.of(), struckSince(harness, ship, java.util.Set.of()),
                "her shields held: nothing aboard was struck");
        // ENV-F9: Science reads the same sample, only while a sensor array still works. Checked before anything is
        // struck: a dive later burns the sensor arrays on her lit side, which is exactly what Science then loses.
        dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge
                .installEnvironmentViews(key -> harness.environment.readout(key));
        try {
            int[] science = harness.bridgeStatus.scienceEnvironment(ship);
            assertArrayEquals(readout(harness, ship).words(), science);
            for (ComponentRecord record : harness.registry.recordsOf(ship)) {
                if (SystemFamily.of(record.typeId()) == SystemFamily.SENSORS) {
                    harness.registry.update(record.key(), ship, record.revision(), record.health().withCurrent(0),
                            ComponentOperatingState.DESTROYED, record.extension(),
                            dev.voidcraft.model.component.ComponentCause.DAMAGE, harness.tick()).orElseThrow();
                }
            }
            assertEquals(0, harness.bridgeStatus.scienceEnvironment(ship)[EnvironmentReadout.WORD_PRESENT]);
        } finally {
            dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.uninstall();
        }
        java.util.Set<dev.voidcraft.model.component.ComponentKey> before = intactKeys(harness, ship);

        // Bubble down, same orbit: nothing stops it, the hull warms into the warning band, and no list wears a
        // sensor: only a strike that beats a cell's armour does anything.
        setShields(harness, ship, false);
        harness.runUntil(manager, 3_000, () -> false);
        EnvironmentReadout bare = readout(harness, ship);
        assertEquals(0, bare.thermalBlockPermille());
        assertEquals(0, bare.shieldSharePermille());
        assertEquals(ThermalBand.WARNING, bare.hullBand(), bare.toString());
        assertTrue(bare.hullCelsius() > shielded.hullCelsius() + 10.0, shielded + " vs " + bare);
        assertTrue(bare.interiorCelsius() < bare.hullCelsius() - 5.0,
                "her reactor loops carry the interior's heat away: " + bare);
        assertTrue(harness.shipConditions.current(ship).levelOf(ShipAlertKind.HULL_HEAT).compareTo(AlertLevel.CAUTION)
                >= 0, "the bridge warns: " + harness.shipConditions.current(ship).causes());
        for (BlockCell cell : struckSince(harness, ship, before)) {
            assertTrue(cell.x() <= middleX(harness, ship), "only equipment on her lit side is struck: " + cell);
        }
        assertAllScorchOnTheLitSide(harness, ship);
        // Two viewers, one snapshot: whoever asks in the same tick reads the same words.
        assertArrayEquals(readout(harness, ship).words(), readout(harness, ship).words());

        // A dive with the bubble up: the sunward face cannot recharge what arrives and collapses; the lit plating
        // burns; the radiation is acute for everyone aboard.
        setShields(harness, ship, true);
        harness.world.moveToDimension(ship, SPACE, DIVE);
        harness.runUntil(manager, 600, () -> harness.shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.STARBOARD).collapsed());
        assertTrue(harness.shields.snapshot(ship).orElseThrow().region(ShieldRegion.STARBOARD).collapsed(),
                "the starboard face could not hold: " + harness.environment.report(ship));
        harness.runUntil(manager, 1_200, () -> !harness.environment.scorched(ship).isEmpty());
        assertTrue(!harness.environment.scorched(ship).isEmpty(),
                "strikes through the damage pipeline burned her plating: " + harness.environment.report(ship));
        assertAllScorchOnTheLitSide(harness, ship);
        long now = harness.tick().tick();
        harness.environment.crewStrike(PLAYER, Optional.of(ship), now);
        assertTrue(harness.environment.crewStrike(PLAYER, Optional.of(ship), now + 20) >= 4.0f, "acute");

        // Retreat with the bubble up: she cools, and the warnings clear.
        harness.world.moveToDimension(ship, SPACE, EARTH_ORBIT);
        harness.runUntil(manager, 5_000, () -> false);
        EnvironmentReadout home = readout(harness, ship);
        assertTrue(home.hullCelsius() < 40.0, "cooled: " + home);
        assertEquals(AlertLevel.NOMINAL,
                harness.shipConditions.current(ship).levelOf(ShipAlertKind.RADIATION_EXPOSURE));
        assertEquals(AlertLevel.NOMINAL, harness.shipConditions.current(ship).levelOf(ShipAlertKind.HULL_HEAT));

        // Restart: her temperatures and the crew's dose come back.
        long dose = harness.environment.crewDose(PLAYER).accumulatedNanoGray();
        double hull = harness.environment.runtime().book()
                .state(ship, dev.voidcraft.model.environment.EnvironmentTuning.defaults()).hullCelsius();
        harness.environment.save();
        EnvironmentHost restarted = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        assertEquals(hull, restarted.runtime().book()
                .state(ship, dev.voidcraft.model.environment.EnvironmentTuning.defaults()).hullCelsius(), 0.001);
        assertEquals(dose, restarted.crewDose(PLAYER).accumulatedNanoGray());
    }

    @Test
    @DisplayName("turning her hands the load to another face, and the polarized hull behind a fallen face takes it")
    void rotationAndPolarization() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = sandbox(harness);
        ShipKey ship = endeavour(manager);
        harness.environment = EnvironmentHost.open(root.resolve("world2"), root.resolve("config2"), null);
        harness.environmentStars = sol();
        harness.world.moveToDimension(ship, SPACE, MERCURY_ORBIT);
        harness.runUntil(manager, 400, () -> harness.environment.faces(ship).surveyed());
        harness.runUntil(manager, 200, () -> false);
        assertEquals(ShieldRegion.STARBOARD, harness.environment.load(ship).heaviest().orElseThrow().face());

        Rotation turned = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2.0);
        harness.world.reposition(ship, MERCURY_ORBIT, turned);
        harness.runUntil(manager, 200, () -> false);
        ShieldRegion expected = FaceExposure.sunward(FaceExposure.weights(Optional.of(
                harness.world.frameOf(ship).toModel(new WorldVector(-1, 0, 0))))).orElseThrow();
        assertNotEquals(ShieldRegion.STARBOARD, expected);
        assertEquals(expected, harness.environment.load(ship).heaviest().orElseThrow().face(),
                "the face now turned to the star carries the load: " + harness.environment.report(ship));

        // Take the shields down unpolarized: nothing but the plating takes it.
        setShields(harness, ship, false);
        harness.runUntil(manager, 100, () -> false);
        assertTrue(harness.environment.load(ship).faces().stream().allMatch(face -> face.fieldAbsorbed() == 0
                && face.shieldAbsorbed() == 0), harness.environment.report(ship));
        // Polarize: once a lit section is charged, the hull field takes what the fallen shield used to hold.
        harness.hullFields.setPolarization(harness.world.handleOf(ship), true, harness.tick());
        harness.runUntil(manager, 1_200, () -> harness.environment.load(ship).faces().stream()
                .anyMatch(face -> face.fieldAbsorbed() > 0));
        boolean litSectionCharged = harness.environment.load(ship).faces().stream()
                .anyMatch(face -> harness.hullFields.report(ship).map(report -> report.sections().get(face.face()))
                        .map(section -> section.capacity() > 0).orElse(false));
        boolean fieldTook = harness.environment.load(ship).faces().stream().anyMatch(face -> face.fieldAbsorbed() > 0);
        assertEquals(litSectionCharged, fieldTook, "the polarized hull takes the load where it is polarized: "
                + harness.environment.report(ship));
    }

    private static ScenarioManager sandbox(ScenarioHarness harness) {
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure().toString());
        ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
        ShipKey ship = run.context().ship(SandboxScenario.ENDEAVOUR).key();
        harness.runUntil(manager, 1_200, () -> read.shields(ship).map(bank -> bank.regions().values().stream()
                .allMatch(state -> state.charge() >= 0.99 * state.capacity())).orElse(false));
        return manager;
    }

    private static ShipKey endeavour(ScenarioManager manager) {
        return manager.active().orElseThrow().context().ship(SandboxScenario.ENDEAVOUR).key();
    }

    private static EnvironmentReadout readout(ScenarioHarness harness, ShipKey ship) {
        return harness.environment.readout(ship).orElseThrow();
    }

    private static java.util.Set<dev.voidcraft.model.component.ComponentKey> intactKeys(
            ScenarioHarness harness, ShipKey ship) {
        java.util.Set<dev.voidcraft.model.component.ComponentKey> keys = new java.util.HashSet<>();
        for (ComponentRecord record : harness.registry.recordsOf(ship)) {
            if (record.health().current() == record.health().maximum()) {
                keys.add(record.key());
            }
        }
        return keys;
    }

    /** The cells of components intact in {@code before} (or all, when it is empty) that have since lost health. */
    private static java.util.Set<BlockCell> struckSince(ScenarioHarness harness, ShipKey ship,
            java.util.Set<dev.voidcraft.model.component.ComponentKey> before) {
        java.util.Set<BlockCell> cells = new java.util.HashSet<>();
        for (ComponentRecord record : harness.registry.recordsOf(ship)) {
            boolean watched = before.isEmpty() || before.contains(record.key());
            if (watched && record.health().current() < record.health().maximum()) {
                cells.add(record.placement().cell());
            }
        }
        return cells;
    }

    private static double middleX(ScenarioHarness harness, ShipKey ship) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (BlockCell cell : harness.world.placedBlocks(ship).keySet()) {
            min = Math.min(min, cell.x());
            max = Math.max(max, cell.x());
        }
        return (min + max) / 2.0;
    }

    /** Every scorched cell lies on the half of her hull facing the star (-X while she is not turned). */
    private static void assertAllScorchOnTheLitSide(ScenarioHarness harness, ShipKey ship) {
        Map<BlockCell, Long> marks = harness.environment.scorched(ship);
        if (marks.isEmpty()) {
            return;
        }
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (BlockCell cell : harness.world.placedBlocks(ship).keySet()) {
            min = Math.min(min, cell.x());
            max = Math.max(max, cell.x());
        }
        double middle = (min + max) / 2.0;
        // A strike that burns through continues inward, so a few marks may lie deeper; the plating it lands on is
        // the lit side's.
        long lit = marks.keySet().stream().filter(cell -> cell.x() <= middle).count();
        assertTrue(lit * 5 >= marks.size() * 4, "scorch is on the lit side of " + min + ".." + max + ": " + marks);
    }

    private static void setShields(ScenarioHarness harness, ShipKey ship, boolean raised) {
        ShieldBankSnapshot bank = harness.shields.snapshot(ship).orElseThrow();
        Map<ShieldRegion, ShieldRegionState> faces = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            faces.put(region, bank.region(region).withEnabled(raised));
        }
        harness.shields.replaceRegions(ship, bank.revision(), faces).orElseThrow();
    }

    private static CelestialRegistry sol() {
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(sol, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(sol, CelestialKind.STAR, sol, CelestialPoint.ORIGIN, 696_000_000L));
        return registry;
    }
}
