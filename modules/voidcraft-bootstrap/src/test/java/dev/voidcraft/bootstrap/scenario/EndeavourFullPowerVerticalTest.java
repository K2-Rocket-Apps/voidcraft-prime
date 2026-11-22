package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.helm.HoverVertical;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0064 Amendment 1: all three Endeavours climb and sink on their full lift, the hold brakes them back to rest
 * and keeps them there, and FINE HOVER is the old steady 10 m/s for landing. Flown through the Helm's own keys and
 * station pipeline under the overworld's gravity and in space, each hull weighed by her own blocks.
 */
class EndeavourFullPowerVerticalTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f011");
    /** The fake engine takes one 1/60 s step a tick. */
    private static final int SECOND = 60;
    /** The Endeavour's measured mass over her block count, as {@code SpaceHoldIntegrationTest} weighs her. */
    private static final double KG_PER_BLOCK = 2_499_300.0 / 2_368;

    @ParameterizedTest(name = "{0} under gravity")
    @ValueSource(strings = {"endeavour", "endeavour2", "endeavour3"})
    void everyEndeavourClimbsOnHerFullLiftAndHolds(String ship) {
        Flight flight = Flight.of(ship, false);
        assertEquals(HoverVertical.FULL, flight.harness.helmCommands.verticalOf(flight.hull.key()),
                "her fit-out set full power");
        double start = flight.altitude();

        flight.press(HelmManeuvers.UP, 6 * SECOND);
        double climb = flight.climb();
        assertTrue(climb > 4 * FlightController.HOVER_CLIMB_METRES_PER_SECOND,
                "six seconds of Up at full power: " + climb + " m/s, not capped at 10");
        assertTrue(Math.abs(flight.horizontal()) < 0.05 * climb, "straight up: " + flight.horizontal());

        flight.press(HelmManeuvers.ALL_STOP, 20 * SECOND);
        assertTrue(Math.abs(flight.climb()) < 0.2, "All Stop braked the climb out: " + flight.climb() + " m/s");
        double held = flight.altitude();
        flight.press(HelmManeuvers.ALL_STOP, 5 * SECOND);
        assertEquals(held, flight.altitude(), 0.5, "and holds her altitude");
        assertTrue(held > start + 200.0, "well above where she started: " + start + " -> " + held);

        flight.press(HelmManeuvers.DOWN, 3 * SECOND);
        double sink = flight.climb();
        assertTrue(sink < -2 * FlightController.HOVER_CLIMB_METRES_PER_SECOND, "Down at full power: " + sink);
        flight.press(HelmManeuvers.ALL_STOP, 15 * SECOND);
        assertTrue(Math.abs(flight.climb()) < 0.2, "All Stop arrested the sink: " + flight.climb() + " m/s");
        double low = flight.altitude();
        flight.press(HelmManeuvers.ALL_STOP, 5 * SECOND);
        assertEquals(low, flight.altitude(), 0.5, "and holds her there");

        // FINE HOVER: the old steady 10 m/s, for landing and positioning.
        assertTrue(flight.ctx.crew().helm(flight.helm, HelmNavKeys.FINE_HOVER).accepted());
        flight.press(HelmManeuvers.ALL_STOP, SECOND / 2);
        assertEquals(HoverVertical.FINE, flight.harness.helmCommands.verticalOf(flight.hull.key()));
        flight.press(HelmManeuvers.DOWN, 8 * SECOND);
        assertEquals(-FlightController.HOVER_CLIMB_METRES_PER_SECOND, flight.climb(), 0.5,
                "FINE sinks at a steady 10 m/s");
        flight.press(HelmManeuvers.UP, 8 * SECOND);
        assertEquals(FlightController.HOVER_CLIMB_METRES_PER_SECOND, flight.climb(), 0.5, "and climbs at it");
        flight.press(HelmManeuvers.ALL_STOP, 6 * SECOND);
        assertTrue(Math.abs(flight.climb()) < 0.2, "and stops: " + flight.climb());
        System.out.println(String.format(Locale.ROOT,
                "full-power %s start=%.1f peak-climb=%.1f held=%.1f sink=%.1f low=%.1f", ship, start, climb, held,
                sink, low));
    }

    @ParameterizedTest(name = "{0} in space")
    @ValueSource(strings = {"endeavour", "endeavour2", "endeavour3"})
    void everyEndeavourClimbsAndStopsAtFullPowerInSpace(String ship) {
        Flight flight = Flight.of(ship, true);
        flight.press(HelmManeuvers.UP, 4 * SECOND);
        double climb = flight.climb();
        assertTrue(climb > 2 * FlightController.HOVER_CLIMB_METRES_PER_SECOND, "Up in space: " + climb + " m/s");
        flight.press(HelmManeuvers.ALL_STOP, 30 * SECOND);
        assertTrue(Math.abs(flight.climb()) < 0.2, "her dorsal mains stopped the climb: " + flight.climb());
        assertTrue(flight.speed() < 0.3, "at rest: " + flight.speed());
    }

    @org.junit.jupiter.api.Test
    void everyOtherHullKeepsTheFineHoverSheAlwaysFlew() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip("strake"));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 60_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        assertEquals(HoverVertical.FINE,
                harness.helmCommands.verticalOf(run.context().ship(SandboxScenario.STRAKE).key()),
                "only the Endeavours fit out at full power");
    }

    /** One Endeavour built in the sandbox and flown from her Helm seat. */
    private record Flight(ScenarioHarness harness, ScenarioManager manager, ScenarioContext ctx, ScenarioShip hull,
            CrewSeat helm) {

        static Flight of(String ship, boolean space) {
            ScenarioHarness harness = new ScenarioHarness();
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            ScenarioManager manager = new ScenarioManager(
                    new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
            harness.step(null);
            manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                    .withShip(ship));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 60_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
            ScenarioContext ctx = run.context();
            ScenarioShip hull = ctx.ship(switch (ship) {
                case "endeavour2" -> EndeavourTwoHull.SHIP_NAME;
                case "endeavour3" -> EndeavourThreeHull.SHIP_NAME;
                default -> SandboxScenario.ENDEAVOUR;
            });
            if (space) {
                harness.world.moveToDimension(hull.key(), DimensionGravity.SPACE,
                        harness.world.frameOf(hull.key()).worldAnchor());
            }
            harness.world.recentreOnBlocks(hull.key(), KG_PER_BLOCK);
            harness.world.gravity(space ? 0.0 : AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
            harness.world.linearDamping(0.0);
            CrewSeat helm = ctx.crew().seat("player at Helm", hull, StationRoles.HELM, true);
            Flight flight = new Flight(harness, manager, ctx, hull, helm);
            flight.press(HelmManeuvers.ALL_STOP, SECOND);
            return flight;
        }

        void press(HelmManeuvers.Key key, int ticks) {
            assertTrue(ctx.crew().helm(helm, key).accepted(), key.toString());
            harness.runUntil(manager, ticks, () -> false);
        }

        double altitude() {
            return harness.world.frameOf(hull.key()).worldAnchor().y();
        }

        double climb() {
            return kinematics().linearVelocityMetresPerSecond().y();
        }

        double horizontal() {
            var v = kinematics().linearVelocityMetresPerSecond();
            return Math.hypot(v.x(), v.z());
        }

        double speed() {
            return kinematics().linearVelocityMetresPerSecond().length();
        }

        private dev.voidcraft.model.ship.ShipKinematics kinematics() {
            return harness.world.state().kinematicsOf(harness.world.handleOf(hull.key())).orElseThrow();
        }
    }
}
