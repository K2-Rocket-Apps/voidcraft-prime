package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.environment.ThermalBand;
import dev.voidcraft.model.environment.ThermalStrikeOrder;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.WorldPoint;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ENV-6 (#1032): the sandbox Endeavour flown through the production power, shield, component and condition systems
 * with the environmental engine wired as the server wires it. Shielded at Mercury's orbit, then bubble down, then a
 * dive at the Sun, then retreat, cooling and a restart. Sol sits at the world origin, 100,000 m to a world metre.
 */
class EnvironmentEndeavourIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000e6e6");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final WorldPoint MERCURY_ORBIT = new WorldPoint(579_090.5, 128.0, 0.5);
    private static final WorldPoint DIVE = new WorldPoint(90_000.5, 128.0, -30_000.5);
    private static final WorldPoint EARTH_ORBIT = new WorldPoint(1_495_979.5, 128.0, 0.5);

    @TempDir
    Path root;

    @Test
    @DisplayName("shields hold Mercury's orbit; bubble down she loses sensors; a dive irradiates; retreat cools her")
    void shieldedUnshieldedDiveRetreatRestart() {
        ScenarioHarness harness = new ScenarioHarness();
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
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ShipKey ship = ctx.ship(SandboxScenario.ENDEAVOUR).key();
        harness.runUntil(manager, 1_200, () -> read.shields(ship).map(bank -> bank.regions().values().stream()
                .allMatch(state -> state.charge() >= 0.99 * state.capacity())).orElse(false));

        harness.environment = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        harness.environmentStars = sol();

        // Bubble up at Mercury's packed orbit: the shields pay watts and hold her under the warning line.
        harness.world.moveToDimension(ship, SPACE, MERCURY_ORBIT);
        harness.runUntil(manager, 3_000, () -> false);
        EnvironmentReadout shielded = readout(harness, ship);
        assertTrue(shielded.thermalBlockPermille() >= 500, "the raised bubble blocks heat: " + shielded);
        assertTrue(shielded.hullCelsius() < 75.0, "shielded she stays under the warning line: " + shielded);
        assertEquals(0, damagedSensors(harness, ship), "and loses nothing");

        // Bubble down, same orbit: warning band, sensors wear first, every surface says so.
        setShields(harness, ship, false);
        harness.runUntil(manager, 3_000, () -> false);
        EnvironmentReadout bare = readout(harness, ship);
        assertEquals(0, bare.thermalBlockPermille());
        assertEquals(ThermalBand.WARNING, bare.hullBand(), bare.toString());
        assertTrue(bare.hottestCelsius() > 40.0, "her rooms have warmed through the hull: " + bare);
        assertTrue(bare.hottestCelsius() < bare.hullCelsius() - 5.0, "and the cooling loops cool them too: " + bare);
        assertTrue(bare.hullCelsius() > shielded.hullCelsius() + 10.0);
        assertTrue(damagedSensors(harness, ship) > 0, "prolonged warning heat costs a sensor");
        assertTrue(bare.interiorCelsius() < bare.hullCelsius() - 5.0,
                "her reactors' spare cooling keeps the interior below the hull: " + bare);
        assertTrue(harness.shipConditions.current(ship).levelOf(ShipAlertKind.HULL_HEAT).compareTo(AlertLevel.CAUTION)
                >= 0, "the bridge warns: " + harness.shipConditions.current(ship).causes());
        // Two viewers, one snapshot: whoever asks in the same tick reads the same words.
        assertArrayEquals(readout(harness, ship).words(), readout(harness, ship).words());

        // A dive: acute radiation hurts everyone aboard within a second.
        harness.world.moveToDimension(ship, SPACE, DIVE);
        harness.runUntil(manager, 60, () -> false);
        long now = harness.tick().tick();
        assertEquals(0.0f, harness.environment.crewStrike(PLAYER, Optional.of(ship), now));
        assertEquals(4.0f, harness.environment.crewStrike(PLAYER, Optional.of(ship), now + 20));

        // Retreat with the bubble back up: she cools, and the radiation warning clears.
        setShields(harness, ship, true);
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

        // ENV-F9: Science reads the same sample, only while a sensor array still works.
        dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge
                .installEnvironmentViews(key -> harness.environment.readout(key));
        try {
            int[] science = harness.bridgeStatus.scienceEnvironment(ship);
            assertArrayEquals(readout(harness, ship).words(), science);
            for (ComponentRecord record : harness.registry.recordsOf(ship)) {
                if (ThermalStrikeOrder.rank(record.typeId()) == 0) {
                    harness.registry.update(record.key(), ship, record.revision(), record.health().withCurrent(0),
                            ComponentOperatingState.DESTROYED, record.extension(),
                            dev.voidcraft.model.component.ComponentCause.DAMAGE, harness.tick()).orElseThrow();
                }
            }
            assertEquals(0, harness.bridgeStatus.scienceEnvironment(ship)[EnvironmentReadout.WORD_PRESENT]);
        } finally {
            dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.uninstall();
        }
    }

    private static EnvironmentReadout readout(ScenarioHarness harness, ShipKey ship) {
        return harness.environment.readout(ship).orElseThrow();
    }

    private static long damagedSensors(ScenarioHarness harness, ShipKey ship) {
        return harness.registry.recordsOf(ship).stream()
                .filter(record -> ThermalStrikeOrder.rank(record.typeId()) == 0)
                .filter(EnvironmentEndeavourIntegrationTest::hurt)
                .count();
    }

    private static boolean hurt(ComponentRecord record) {
        return record.health().current() < record.health().maximum()
                && record.operatingState() != ComponentOperatingState.OPERATIONAL;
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
