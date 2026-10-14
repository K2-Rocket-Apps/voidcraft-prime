package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario solo} in process (ADR-0126): the Halcyon is built and fitted, her one Conn seat is bound, a seat
 * there flies, designates and fires through the ordinary station pipeline with no other station aboard, and the drone
 * holds its fire until somebody holds her Conn.
 */
class SoloScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000050a1");
    /** The Endeavour's measured mass per block, as {@code EndeavourHelmSupportTest} uses it. */
    private static final double KG_PER_BLOCK = 2_499_300.0 / 2_368;

    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new SoloScenario()),
                harness.systems, stage);
        final ScenarioRun run;

        Rig() {
            harness.step(null);
            manager.start("solo", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
            run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript());
        }

        String transcript() {
            return String.join("\n", stage.announcements());
        }
    }

    @Test
    void sheIsBuiltWithOneConnSeatAndHerLightCoreRunsUncapped() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ShipKey halcyon = ctx.ship(HalcyonHull.SHIP_NAME).key();
        assertEquals(1, ctx.systems().stations().stationsOf(halcyon, StationRoles.CONN).size(), "one Conn seat");
        for (var role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL)) {
            assertTrue(ctx.systems().stations().stationsOf(halcyon, role).isEmpty(), "no " + role + " station");
        }
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        assertEquals(HalcyonHull.PHASERS.size(), read.components(halcyon, WeaponTypes.PHASER_ARRAY).size());
        assertFalse(read.reactors(halcyon).isEmpty(), "her core was discovered");
        rig.harness.runUntil(rig.manager, 200, () -> false);
        read.reactors(halcyon).values().forEach(status ->
                assertEquals(ReactorMode.RUNNING, status.state().mode(), "her light core runs with no cap: " + status));
        assertTrue(rig.transcript().contains("Halcyon built: " + HalcyonHullTest.BLOCKS + " blocks"), rig.transcript());
        rig.manager.stop();
    }

    @Test
    void theDroneHoldsFireUntilTheConnIsTakenThenTheConnFightsBack() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ShipKey halcyon = ctx.ship(HalcyonHull.SHIP_NAME).key();
        ShipKey drone = ctx.ship(SandboxScenario.DRONE).key();
        rig.harness.runUntil(rig.manager, SoloScenario.DRONE_FIRE_GAP_TICKS * 2, () -> false);
        assertFalse(rig.transcript().contains("the drone opens fire"), "nobody holds her Conn yet");

        CrewSeat conn = ctx.crew().seat("pilot at the Conn", ctx.ship(HalcyonHull.SHIP_NAME), StationRoles.CONN,
                true);
        rig.harness.runUntil(rig.manager, SoloScenario.DRONE_FIRE_GAP_TICKS + 4, () -> false);
        assertTrue(rig.transcript().contains("the drone opens fire"), rig.transcript());
        assertTrue(ctx.crew().history().stream().anyMatch(line -> line.contains("Target Drone gunner pressed Fire")),
                "the drone's gunner presses Fire once the Conn is taken: " + ctx.crew().history());

        // The one seat designates the drone and fires her phasers: WEAPONS through the CONN role.
        Optional<ShipKey> held = Optional.empty();
        for (int press = 0; press < 8 && !held.equals(Optional.of(drone)); press++) {
            CrewAction next = ctx.crew().nextTarget(conn);
            rig.harness.runUntil(rig.manager, 20, () -> false);
            held = ctx.crew().designated(conn);
            rig.run.note("conn " + next.describe());
        }
        assertEquals(Optional.of(drone), held, "the Conn's own array designates the drone: "
                + ctx.crew().history());
        // Her survey array looks forward, so the Conn classifies what she is pointed at and the lock completes:
        // a light search array alone resolves nothing past a bearing and a range band.
        ScenarioReadouts locks = new ScenarioReadouts(ctx.systems());
        rig.harness.runUntil(rig.manager, 600, () -> locks.lock(conn, drone) == LockState.LOCKED);
        assertEquals(LockState.LOCKED, locks.lock(conn, drone), "the Conn locks the drone: "
                + locks.contact(conn, drone).map(c -> c.tier() + " " + c.state()).orElse("no contact"));
        assertTrue(locks.contact(conn, drone).map(c -> c.tier().atLeast(ScanTier.BETTER)).orElse(false),
                "the drone is classified");
        CrewAction fire = ctx.crew().fire(conn);
        rig.harness.runUntil(rig.manager, 4, () -> false);
        assertTrue(fire.refusedLocally().isEmpty(), fire.describe());
        String report = ctx.crew().drainReport(fire);
        assertFalse(report.contains("REFUSED") || report.contains("NOT_AUTHORISED"), report);
        assertTrue(ctx.crew().history().stream().anyMatch(line -> line.contains(halcyon.toString())
                || line.contains("pilot at the Conn")), ctx.crew().history().toString());
        rig.manager.stop();
    }

    @Test
    void everyManeuverFromTheConnKeepsCarryingHerWeight() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ScenarioShip halcyon = ctx.ship(HalcyonHull.SHIP_NAME);
        rig.harness.world.recentreOnBlocks(halcyon.key(), KG_PER_BLOCK);
        rig.harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
        rig.harness.runUntil(rig.manager, 3, () -> false);
        CrewSeat conn = ctx.crew().seat("pilot at the Conn", halcyon, StationRoles.CONN, true);
        List<String> failures = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        for (HelmManeuvers.Key key : List.of(HelmManeuvers.ALL_STOP, HelmManeuvers.FORWARD, HelmManeuvers.BACK,
                HelmManeuvers.PORT, HelmManeuvers.STARBOARD, HelmManeuvers.YAW_LEFT, HelmManeuvers.YAW_RIGHT,
                HelmManeuvers.PITCH_UP, HelmManeuvers.PITCH_DOWN, HelmManeuvers.ROLL_LEFT,
                HelmManeuvers.ROLL_RIGHT)) {
            CrewAction press = ctx.crew().helm(conn, key);
            rig.harness.runUntil(rig.manager, 3, () -> false);
            assertTrue(press.refusedLocally().isEmpty(), press.describe());
            PropulsionSolution s = ctx.systems().propulsion().solutionOf(halcyon.key()).orElseThrow();
            double mass = rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(halcyon.key()))
                    .orElseThrow().mass().massKg();
            double weight = mass * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
            double asked = s.request().supportMetresPerSecondSquared().length() * mass;
            if (asked < 0.99 * weight) {
                failures.add(key.translationKey() + " asked for " + asked / weight + " of her weight");
            }
            double y = s.allocation().achieved().forceNewtons().y();
            log.append(String.format("%-28s outcome=%s achievedY/W=%.3f%n", key.translationKey(),
                    s.allocation().outcome(), y / weight));
            if (y < 0.95 * weight) {
                failures.add(key.translationKey() + " delivered " + y / weight + " of her weight");
            }
        }
        rig.manager.stop();
        assertTrue(failures.isEmpty(), failures + "\n" + log);
    }
}
