package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRoles;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0091 in process: a course set at the sandbox <i>Endeavour</i>'s Helm flies on when her pilot stands
 * up or logs out, through the same station pipeline, autopilot, {@code FlightController} and allocator a
 * seated pilot's course flies through. Nothing here writes a stick or an order for the keeper: the pilot's
 * seat presses the Helm's keys, the console's close path asks the keeper to keep the course
 * ({@code BridgeStationBlockEntity.onMenuClosed}) and the disconnect path asks it for every seat the
 * player held ({@code VoidcraftBootstrap}'s disconnect hook), and the seat is then closed as a console
 * closes it.
 */
class CourseKeeperIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c091");
    private static final double KG_PER_BLOCK = 2_499_300.0 / 2_368;
    /** Ship +Z, every blueprint's bow. */
    private static final ModelVector BOW = new ModelVector(0, 0, 1);

    @Test
    @DisplayName("CRUISE: she keeps going ahead, level, after her pilot stands up, until a crew member takes the Helm")
    void cruiseFliesOnAfterThePilotStandsUp() {
        Flight flight = Flight.start();
        ShipKey ship = flight.endeavour().key();
        ShipFrame start = flight.frame();
        WorldVector bow = start.toWorld(BOW);
        assertTrue(flight.crew().helm(flight.helm(), HelmNavKeys.CRUISE).accepted(), "the CRUISE key is admitted");
        flight.run(2);
        assertEquals(AutopilotMode.CRUISE, flight.autopilot().mode(), flight.autopilot().toString());

        // The pilot stands up. The console asks the keeper first, then closes the seat.
        assertTrue(flight.harness().courseKeeper.keep(flight.helm().session(), flight.harness().tick()),
                "a set course is kept");
        flight.crew().release(flight.helm(), flight.harness().tick());
        assertTrue(flight.harness().stationGateway.leaseOf(flight.helm().session()).isEmpty());
        assertTrue(flight.harness().courseKeeper.keeping(ship));

        flight.run(30 * 60);
        assertEquals(AutopilotMode.CRUISE, flight.autopilot().mode(), "still cruising half a minute later: "
                + flight.autopilot() + " " + keeper(flight));
        double run = along(start.worldAnchor(), flight.position(), bow);
        assertTrue(run > 40.0, "she flew on ahead: " + run + " m in 30 s, " + flight.autopilot());
        assertTrue(Math.abs(flight.position().y() - start.worldAnchor().y()) < 2.0,
                "level at the height she had: " + flight.position().y() + " against " + start.worldAnchor().y());
        assertTrue(lateral(start.worldAnchor(), flight.position(), bow) < 3.0,
                "on the heading she had: " + lateral(start.worldAnchor(), flight.position(), bow) + " m off it");
        assertTrue(keeper(flight).contains("course kept since tick"), keeper(flight));

        // A crew member sits down at the Helm and takes its controls: the course is theirs, still flying.
        CrewSeat relief = flight.crew().seat("relief pilot", flight.endeavour(), StationRoles.HELM, true);
        flight.run(2);
        assertFalse(flight.harness().courseKeeper.keeping(ship), keeper(flight));
        assertTrue(keeper(flight).contains("handed back to the crew"), keeper(flight));
        assertTrue(flight.harness().stationGateway.leaseOf(relief.session()).isPresent(), "the relief holds the Helm");
        assertEquals(AutopilotMode.CRUISE, flight.autopilot().mode(), "and the course flies on under them");
        double before = along(start.worldAnchor(), flight.position(), bow);
        flight.run(120);
        assertTrue(along(start.worldAnchor(), flight.position(), bow) > before + 1.0, "still going");

        // Until they change it.
        assertTrue(flight.crew().helm(relief, HelmManeuvers.ALL_STOP).accepted());
        flight.run(2);
        assertEquals(AutopilotMode.OFF, flight.autopilot().mode());
    }

    @Test
    @DisplayName("GO TO: a pilot who logs out mid-course leaves her flying to the waypoint and stopping there")
    void goToArrivesAfterThePilotLogsOut() {
        Flight flight = Flight.start();
        ShipKey ship = flight.endeavour().key();
        ShipFrame start = flight.frame();
        WorldVector bow = start.toWorld(BOW);
        WorldPoint waypoint = new WorldPoint(start.worldAnchor().x() + 60.0 * bow.x(), start.worldAnchor().y(),
                start.worldAnchor().z() + 60.0 * bow.z());
        assertTrue(flight.crew().goTo(flight.helm(), waypoint).accepted());
        flight.run(60);
        assertEquals(AutopilotStatus.EN_ROUTE, flight.autopilot().status(), flight.autopilot().toString());

        // The disconnect hook keeps every Helm the player held, then the disconnect closes their seats.
        assertEquals(1, flight.harness().courseKeeper.keepAll(flight.helm().actor(), flight.harness().tick()));
        assertEquals(1, flight.harness().stationGateway.disconnect(flight.helm().actor(), flight.harness().tick()));
        assertTrue(flight.harness().courseKeeper.keeping(ship));

        int tick = 0;
        while (tick < 90 * 60 && !(flight.autopilot().status() == AutopilotStatus.ARRIVED
                && distance(flight.position(), waypoint) <= 3.0 && flight.speed() < 0.5)) {
            flight.run(1);
            tick++;
        }
        assertEquals(AutopilotStatus.ARRIVED, flight.autopilot().status(), flight.autopilot() + " " + keeper(flight));
        assertTrue(distance(flight.position(), waypoint) <= 3.0, "arrived with nobody aboard: "
                + distance(flight.position(), waypoint) + " m off");
        flight.run(300);
        assertTrue(distance(flight.position(), waypoint) <= 3.0, "and held there");
        assertTrue(flight.harness().courseKeeper.keeping(ship), "a course that arrived still holds her there");
    }

    @Test
    @DisplayName("nothing set: a pilot who stands up leaves her holding station, and the Helm is free")
    void nothingSetIsNotKept() {
        Flight flight = Flight.start();
        assertFalse(flight.harness().courseKeeper.keep(flight.helm().session(), flight.harness().tick()));
        assertFalse(flight.harness().courseKeeper.keeping(flight.endeavour().key()));
        flight.crew().release(flight.helm(), flight.harness().tick());
        flight.run(2);
        assertTrue(flight.harness().stationGateway.leasesAt(flight.helm().station().id()).isEmpty(),
                "nobody holds her Helm");
        assertEquals(Optional.empty(), flight.harness().courseKeeper.describe(flight.endeavour().key()));
    }

    @Test
    @DisplayName("FOLLOW: the keeper's own seat finds the pilot's target again and she keeps following it")
    void followFindsItsTargetAgain() {
        Flight flight = Flight.start();
        ShipKey ship = flight.endeavour().key();
        ShipKey drone = flight.ctx().ship(SandboxScenario.DRONE).key();
        for (int press = 0; press < 8 && !navTarget(flight, drone); press++) {
            flight.crew().nextNavTarget(flight.helm());
            flight.run(2);
        }
        assertTrue(navTarget(flight, drone), "the pilot selected the drone: " + flight.autopilot());
        assertTrue(flight.crew().helm(flight.helm(), HelmNavKeys.FOLLOW).accepted());
        flight.run(2);
        assertEquals(AutopilotMode.FOLLOW, flight.autopilot().mode(), flight.autopilot().toString());

        assertTrue(flight.harness().courseKeeper.keep(flight.helm().session(), flight.harness().tick()));
        flight.crew().release(flight.helm(), flight.harness().tick());
        flight.run(200);
        assertTrue(keeper(flight).contains("FOLLOW on ship#" + drone.value()), keeper(flight));
        assertEquals(AutopilotMode.FOLLOW, flight.autopilot().mode(), flight.autopilot() + " " + keeper(flight));
        assertTrue(flight.autopilot().target().isPresent(), "following the keeper's own selection");
        assertTrue(flight.harness().courseKeeper.keeping(ship));
    }

    @Test
    @DisplayName("FOLLOW handed back: the crew member who sits down keeps following, on their own seat's picture")
    void followFliesOnWhenTheCrewTakeItBack() {
        Flight flight = Flight.start();
        ShipKey ship = flight.endeavour().key();
        ShipKey drone = flight.ctx().ship(SandboxScenario.DRONE).key();
        for (int press = 0; press < 8 && !navTarget(flight, drone); press++) {
            flight.crew().nextNavTarget(flight.helm());
            flight.run(2);
        }
        assertTrue(flight.crew().helm(flight.helm(), HelmNavKeys.FOLLOW).accepted());
        flight.run(2);
        assertTrue(flight.harness().courseKeeper.keep(flight.helm().session(), flight.harness().tick()));
        flight.crew().release(flight.helm(), flight.harness().tick());
        flight.run(200);
        assertTrue(keeper(flight).contains("FOLLOW on ship#" + drone.value()), keeper(flight));

        // Live, 2026-10-01: the course was handed back on the keeper's seat's picture, that seat closed, and FOLLOW
        // held at TARGET_LOST the moment the pilot sat down. It must fly on the relief's own picture of the drone.
        CrewSeat relief = flight.crew().seat("relief pilot", flight.endeavour(), StationRoles.HELM, true);
        flight.run(200);
        assertFalse(flight.harness().courseKeeper.keeping(ship), keeper(flight));
        assertTrue(keeper(flight).contains("handed back to the crew"), keeper(flight));
        assertEquals(AutopilotMode.FOLLOW, flight.autopilot().mode(), flight.autopilot().toString());
        assertTrue(flight.autopilot().status() != AutopilotStatus.TARGET_LOST, flight.autopilot().toString());
        ObserverId reliefSeat = new ObserverId(relief.session().session());
        assertEquals(Optional.of(reliefSeat), flight.autopilot().target().map(target -> target.observer()),
                "flown on the relief's seat: " + flight.autopilot());
        assertTrue(flight.harness().navigableContacts.selected(reliefSeat).isPresent(),
                "and their Helm shows the drone as its target");
    }

    /** Whether the pilot's seat has this ship selected as its navigation target. */
    private static boolean navTarget(Flight flight, ShipKey target) {
        ObserverId observer = new ObserverId(flight.helm().session().session());
        return flight.harness().navigableContacts.selected(observer)
                .flatMap(token -> flight.harness().knowledge.knowledgeOf(observer)
                        .flatMap(held -> held.byToken(token)))
                .filter(record -> record.target().equals(target))
                .isPresent();
    }

    private static String keeper(Flight flight) {
        return flight.harness().courseKeeper.describe(flight.endeavour().key()).orElse("(never kept)");
    }

    /** How far she has come along the line she was pointed down, horizontally. */
    private static double along(WorldPoint from, WorldPoint to, WorldVector bow) {
        double horizontal = Math.hypot(bow.x(), bow.z());
        return ((to.x() - from.x()) * bow.x() + (to.z() - from.z()) * bow.z()) / horizontal;
    }

    /** How far she is off that line, horizontally. */
    private static double lateral(WorldPoint from, WorldPoint to, WorldVector bow) {
        double horizontal = Math.hypot(bow.x(), bow.z());
        return Math.abs((to.x() - from.x()) * bow.z() - (to.z() - from.z()) * bow.x()) / horizontal;
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Her blocks as point masses about their own centroid: the tensor Valkyrien Skies integrates. */
    private static InertiaTensor inertiaOfBlocks() {
        var cells = EndeavourHull.blueprint().blocks().keySet();
        double cx = cells.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double cy = cells.stream().mapToDouble(cell -> cell.y() + 0.5).average().orElseThrow();
        double cz = cells.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        double xx = 0;
        double yy = 0;
        double zz = 0;
        double xy = 0;
        double xz = 0;
        double yz = 0;
        for (var cell : cells) {
            double x = cell.x() + 0.5 - cx;
            double y = cell.y() + 0.5 - cy;
            double z = cell.z() + 0.5 - cz;
            xx += KG_PER_BLOCK * (y * y + z * z);
            yy += KG_PER_BLOCK * (x * x + z * z);
            zz += KG_PER_BLOCK * (x * x + y * y);
            xy -= KG_PER_BLOCK * x * y;
            xz -= KG_PER_BLOCK * x * z;
            yz -= KG_PER_BLOCK * y * z;
        }
        return new InertiaTensor(xx, xy, xz, xy, yy, yz, xz, yz, zz);
    }

    /** The sandbox Endeavour in the air at her Helm, weighed and turned by her own blocks. */
    private record Flight(ScenarioHarness harness, ScenarioManager manager, ScenarioContext ctx,
            ScenarioShip endeavour, CrewSeat helm) {

        static Flight start() {
            ScenarioHarness harness = new ScenarioHarness();
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            ScenarioManager manager = new ScenarioManager(
                    new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
            harness.step(null);
            manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                    .withShip(CommandShips.ENDEAVOUR.id()));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
            ScenarioContext ctx = run.context();
            ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
            CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
            harness.world.recentreOnBlocks(endeavour.key(), KG_PER_BLOCK);
            harness.world.setMomentOfInertia(endeavour.key(), inertiaOfBlocks());
            harness.world.integrateRotation(true);
            harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
            harness.world.linearDamping(0.0);
            Flight flight = new Flight(harness, manager, ctx, endeavour, helm);
            // Lift her clear of the pad and let her settle at All Stop before anything is ordered.
            flight.crew().helm(helm, HelmManeuvers.UP);
            flight.run(120);
            flight.crew().helm(helm, HelmManeuvers.ALL_STOP);
            flight.run(240);
            return flight;
        }

        ScriptedCrew crew() {
            return ctx.crew();
        }

        void run(int ticks) {
            harness.runUntil(manager, ticks, () -> false);
        }

        AutopilotView autopilot() {
            return harness.helm.autopilotOf(endeavour.key());
        }

        ShipFrame frame() {
            return harness.world.frameOf(endeavour.key());
        }

        ShipKinematics kinematics() {
            return harness.world.state().kinematicsOf(harness.world.handleOf(endeavour.key())).orElseThrow();
        }

        WorldPoint position() {
            return frame().worldAnchor();
        }

        double speed() {
            return kinematics().linearVelocityMetresPerSecond().length();
        }
    }
}
