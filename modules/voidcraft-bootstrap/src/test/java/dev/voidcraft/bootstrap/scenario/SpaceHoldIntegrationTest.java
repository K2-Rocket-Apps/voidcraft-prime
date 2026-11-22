package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A climb in {@code voidcraft:space} stops where the pilot lets go, as it does in the overworld.
 *
 * <p>Valkyrien Skies applies no gravity in space, so nothing but her own thrusters ever slows a hull there. The
 * Endeavour had nothing that pushed down: one Up press left her rising at 7.4 m/s through every All Stop and Down
 * after it, and the levelling her one-way lift engines made pushed her on a little faster. The Strake had 1 MN
 * against her ten thousand tonnes. Both now carry dorsal lift engines, and the Helm's hold in space keeps her at
 * rest on every released axis ({@code FlightEnvironment}). Each hull is weighed and turned by her own blocks.
 */
class SpaceHoldIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000005ac");
    /** The fake engine takes one 1/60 s step a tick. */
    private static final int SECOND = 60;

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"endeavour", "strake"})
    void aClimbInSpaceStopsWhereThePilotLetsGo(String ship) {
        Flight flight = Flight.inSpace(ship);
        double start = flight.altitude();

        flight.press(HelmManeuvers.UP, 2 * SECOND);
        assertTrue(flight.climb() > 3.0, "Up climbs: " + flight.climb() + " m/s");

        flight.press(HelmManeuvers.ALL_STOP, 8 * SECOND);
        double held = flight.altitude();
        assertTrue(held > start + 5.0, "she climbed and stopped above where she started: " + start + " -> " + held);
        assertTrue(Math.abs(flight.climb()) < 0.05, "and is no longer climbing: " + flight.climb() + " m/s");
        flight.press(HelmManeuvers.ALL_STOP, 5 * SECOND);
        assertEquals(held, flight.altitude(), 0.25, "she stays there");
        assertTrue(flight.speed() < 0.05, "at rest: " + flight.speed() + " m/s");

        flight.press(HelmManeuvers.DOWN, 2 * SECOND);
        assertTrue(flight.climb() < -3.0, "Down sinks her: " + flight.climb() + " m/s");
        flight.press(HelmManeuvers.ALL_STOP, 8 * SECOND);
        assertTrue(Math.abs(flight.climb()) < 0.05, "and All Stop holds her again: " + flight.climb() + " m/s");
        assertTrue(flight.altitude() < held - 3.0, "lower than before: " + flight.altitude());
        System.out.println(String.format(Locale.ROOT, "space-hold %s start=%.2f held=%.2f after-down=%.2f speed=%.4f",
                ship, start, held, flight.altitude(), flight.speed()));
    }

    /** One hull built in the sandbox, moved into space, and flown from her Helm seat. */
    private record Flight(ScenarioHarness harness, ScenarioManager manager, ScenarioContext ctx, ScenarioShip hull,
            CrewSeat helm) {

        static Flight inSpace(String ship) {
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
            boolean strake = ship.equals("strake");
            ScenarioShip hull = ctx.ship(strake ? SandboxScenario.STRAKE : SandboxScenario.ENDEAVOUR);
            // The fake stage builds in the overworld; the ship is what is under test, so she is carried to space.
            harness.world.moveToDimension(hull.key(), DimensionGravity.SPACE,
                    harness.world.frameOf(hull.key()).worldAnchor());
            assertEquals(DimensionGravity.SPACE, harness.world.frameOf(hull.key()).dimension());
            Set<BlockCell> cells = (strake ? StrakeHull.blueprint() : EndeavourHull.blueprint()).blocks().keySet();
            double kgPerBlock = strake ? 1_000.0 : 2_499_300.0 / 2_368;
            harness.world.recentreOnBlocks(hull.key(), kgPerBlock);
            harness.world.setMomentOfInertia(hull.key(), inertiaOf(cells, kgPerBlock));
            harness.world.integrateRotation(true);
            harness.world.gravity(DimensionGravity.metresPerSecondSquared(DimensionGravity.SPACE));
            harness.world.linearDamping(0.0);
            CrewSeat helm = ctx.crew().seat("player at Helm", hull, StationRoles.HELM, true);
            // ADR-0064 D9 and D10 are FINE HOVER's law since Amendment 1; the Endeavours fit out FULL.
            assertTrue(ctx.crew().vertical(helm, dev.voidcraft.model.helm.HoverVertical.FINE).accepted());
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

        double speed() {
            return kinematics().linearVelocityMetresPerSecond().length();
        }

        private dev.voidcraft.model.ship.ShipKinematics kinematics() {
            return harness.world.state().kinematicsOf(harness.world.handleOf(hull.key())).orElseThrow();
        }

        /** Her blocks as point masses about their own centroid: the tensor Valkyrien Skies integrates. */
        private static InertiaTensor inertiaOf(Set<BlockCell> cells, double kgPerBlock) {
            double cx = cells.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
            double cy = cells.stream().mapToDouble(cell -> cell.y() + 0.5).average().orElseThrow();
            double cz = cells.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
            double xx = 0;
            double yy = 0;
            double zz = 0;
            double xy = 0;
            double xz = 0;
            double yz = 0;
            for (BlockCell cell : cells) {
                double x = cell.x() + 0.5 - cx;
                double y = cell.y() + 0.5 - cy;
                double z = cell.z() + 0.5 - cz;
                xx += kgPerBlock * (y * y + z * z);
                yy += kgPerBlock * (x * x + z * z);
                zz += kgPerBlock * (x * x + y * y);
                xy -= kgPerBlock * x * y;
                xz -= kgPerBlock * x * z;
                yz -= kgPerBlock * y * z;
            }
            return new InertiaTensor(xx, xy, xz, xy, yy, yz, xz, yz, zz);
        }
    }
}
