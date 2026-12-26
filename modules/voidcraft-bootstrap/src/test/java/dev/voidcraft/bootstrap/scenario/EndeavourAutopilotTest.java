package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.ship.InertiaTensor;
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
 * Issue #283's in-process acceptance: the sandbox <i>Endeavour</i>, weighed by her own blocks and
 * flying under gravity, is sent to a waypoint 60 m ahead by her Helm seat's Go To — through the
 * station pipeline, the autopilot, {@code FlightController}, the allocator and P10, with no stick
 * written by the test — and stops there, within 3 m and 0.5 m/s, and stays.
 *
 * <p>Her braking is the hard part and the reason this is a scenario rather than a unit test: her
 * main engines push her forward at about 4 m/s², but only two 250 kN bow thrusters can stop her,
 * about 0.2 m/s². An autopilot that planned its stop from the main engines' figure would carry
 * her tens of metres past the mark.
 */
class EndeavourAutopilotTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a283");
    private static final double KG_PER_BLOCK = 2_499_300.0 / 2_368;
    /** Ninety simulated seconds: the fake engine takes one 1/60 s step a tick. */
    private static final int ARRIVAL_BUDGET_TICKS = 90 * 60;
    /** Ship +Z, every blueprint's bow. */
    private static final ModelVector BOW = new ModelVector(0, 0, 1);

    @Test
    @DisplayName("At rest her interception capability counts her main engines, which her idle solve leaves out")
    void atRestHerInterceptionCapabilityCountsHerMainEngines() {
        Flight flight = Flight.start();
        var key = flight.endeavour().key();
        flight.run(5);
        double capability = flight.harness().helm.interceptAcceleration(key).orElseThrow();
        // Her idle solve admits no spinal main engine (ADR-0040's alignment cone needs a demand along it): read from
        // that set, the 2026-12-23 live run refused her INCAPABLE at 0.00 m/s^2 with every engine intact.
        double fromIdleSolve = dev.voidcraft.model.helm.AutopilotGuidance.achievableAcceleration(
                flight.harness().propulsion.solutionOf(key).orElseThrow(),
                dev.voidcraft.model.helm.FlightController.FORWARD, 1.0);
        assertTrue(capability > 1.0, "her mains give her more than 1 m/s^2 along the bow: " + capability);
        assertTrue(capability > fromIdleSolve, "more than the idle solve's set alone: " + capability + " against "
                + fromIdleSolve + " N/kg");
    }

    @Test
    @DisplayName("Go To 60 m ahead: she flies there on her own engines and stops within 3 m and 0.5 m/s")
    void sheFliesToAWaypointAndStops() {
        Flight flight = Flight.start();
        ShipFrame start = flight.frame();
        WorldVector bow = start.toWorld(BOW);
        WorldPoint waypoint = new WorldPoint(
                start.worldAnchor().x() + 60.0 * bow.x(),
                start.worldAnchor().y(),
                start.worldAnchor().z() + 60.0 * bow.z());
        assertEquals(60.0, distance(start.worldAnchor(), waypoint), 0.5, "a waypoint 60 m off her bow");

        assertTrue(flight.crew().goTo(flight.helm(), waypoint).accepted(), "the Helm seat's Go To is admitted");
        flight.run(2);
        assertEquals(AutopilotMode.GOTO, flight.autopilot().mode(), "the command reached the autopilot");

        double peakSpeed = 0.0;
        double overshoot = 0.0;
        int tick = 0;
        while (tick < ARRIVAL_BUDGET_TICKS && !arrived(flight, waypoint)) {
            flight.run(1);
            tick++;
            peakSpeed = Math.max(peakSpeed, flight.speed());
            overshoot = Math.max(overshoot, past(flight.position(), waypoint, bow));
        }
        assertTrue(arrived(flight, waypoint), "arrived within " + ARRIVAL_BUDGET_TICKS + " ticks: "
                + distance(flight.position(), waypoint) + " m off at " + flight.speed() + " m/s, "
                + flight.autopilot());
        assertTrue(peakSpeed > 1.0, "she actually flew there: peak " + peakSpeed + " m/s");
        assertTrue(overshoot <= AutopilotGuidanceBounds.TOLERANCE, "she never ran past the mark by more than"
                + " the tolerance: " + overshoot + " m");
        assertEquals(AutopilotStatus.ARRIVED, flight.autopilot().status(), flight.autopilot().toString());

        // And she stays: no overshoot past the tolerance while the autopilot holds her there.
        double worst = 0.0;
        for (int hold = 0; hold < 300; hold++) {
            flight.run(1);
            worst = Math.max(worst, distance(flight.position(), waypoint));
        }
        assertTrue(worst <= AutopilotGuidanceBounds.TOLERANCE, "held within tolerance: worst " + worst + " m");
        assertTrue(flight.speed() < AutopilotGuidanceBounds.SPEED, "at rest: " + flight.speed() + " m/s");
        assertTrue(Math.abs(flight.position().y() - start.worldAnchor().y()) < 1.0,
                "at the altitude she was given: " + flight.position().y());
        System.out.println(String.format(java.util.Locale.ROOT,
                "issue-283 endeavour-goto arrivedAfterTicks=%d peakSpeed=%.2fm/s overshoot=%.2fm"
                        + " heldWithin=%.2fm braking=%.3fm/s2",
                tick, peakSpeed, overshoot, worst, flight.autopilot().brakingMetresPerSecondSquared()));
    }

    @Test
    @DisplayName("any manual key releases the autopilot mid-flight, and All Stop and E-STOP do too")
    void aManualKeyReleasesTheAutopilot() {
        Flight flight = Flight.start();
        ShipFrame start = flight.frame();
        WorldVector bow = start.toWorld(BOW);
        WorldPoint waypoint = new WorldPoint(start.worldAnchor().x() + 200.0 * bow.x(), start.worldAnchor().y(),
                start.worldAnchor().z() + 200.0 * bow.z());
        flight.crew().goTo(flight.helm(), waypoint);
        flight.run(120);
        assertEquals(AutopilotStatus.EN_ROUTE, flight.autopilot().status(), flight.autopilot().toString());

        flight.crew().helm(flight.helm(), HelmManeuvers.YAW_LEFT);
        flight.run(2);
        assertEquals(AutopilotMode.OFF, flight.autopilot().mode());
        assertEquals(Optional.of(AutopilotRelease.MANUAL_INPUT), flight.autopilot().lastRelease());

        flight.crew().helm(flight.helm(), HelmNavKeys.HOLD);
        flight.run(2);
        assertEquals(AutopilotMode.HOLD, flight.autopilot().mode());
        flight.crew().helm(flight.helm(), HelmManeuvers.ALL_STOP);
        flight.run(2);
        assertEquals(Optional.of(AutopilotRelease.ALL_STOP), flight.autopilot().lastRelease());

        flight.crew().helm(flight.helm(), HelmNavKeys.HOLD);
        flight.run(2);
        flight.crew().helm(flight.helm(), HelmManeuvers.EMERGENCY_STOP);
        flight.run(2);
        assertEquals(Optional.of(AutopilotRelease.EMERGENCY_STOP), flight.autopilot().lastRelease());
    }

    @Test
    @DisplayName("the throttle keys move her lever through the pipeline, and the lever scales her stick")
    void throttleKeysScaleTheStick() {
        Flight flight = Flight.start();
        for (int press = 0; press < 9; press++) {
            CrewAction action = flight.crew().helm(flight.helm(), HelmNavKeys.THROTTLE_DOWN_TEN);
            assertTrue(action.accepted(), action.describe());
            // A key a tick, as a hand presses them.
            flight.run(1);
        }
        flight.run(2);
        assertEquals(100, flight.harness().helm.throttleOf(flight.endeavour().key()).permille(),
                "nine presses of -10% leave the lever at 10%");
        flight.crew().helm(flight.helm(), HelmManeuvers.FORWARD);
        flight.run(3);
        double demanded = flight.harness().propulsion.solutionOf(flight.endeavour().key()).orElseThrow()
                .request().linearMetresPerSecondSquared().z();
        assertEquals(0.1 * AssistGains.STANDARD.stickLinearMetresPerSecondSquared(), demanded, 0.3,
                "a Forward key at 10% asks for a tenth of a full key's acceleration");
    }

    @Test
    @DisplayName("ORBIT (ADR-0093): she circles the drone broadside at the standoff, at her height")
    void sheOrbitsTheDrone() {
        Flight flight = Flight.start(true);
        ScenarioShip drone = flight.ctx().ship(SandboxScenario.DRONE);
        for (int press = 0; press < 8 && flight.autopilot().target().isEmpty() && !navSelected(flight); press++) {
            flight.crew().nextNavTarget(flight.helm());
            flight.run(2);
        }
        assertTrue(navSelected(flight), "the Helm selected a contact");
        double standoff = 60.0;
        assertTrue(flight.crew().autopilot(flight.helm(),
                dev.voidcraft.model.helm.AutopilotOrder.orbit(standoff, 90.0)).accepted());
        double height = flight.position().y();
        flight.run(2);
        assertEquals(AutopilotMode.ORBIT, flight.autopilot().mode(), flight.autopilot().toString());

        // Settle onto the circle, then measure a minute of it.
        flight.run(30 * 60);
        double swept = 0.0;
        double worstRadiusError = 0.0;
        double speedSum = 0.0;
        int samples = 0;
        double previous = angleAround(flight, drone);
        for (int second = 0; second < 60; second++) {
            flight.run(20);
            double angle = angleAround(flight, drone);
            double step = angle - previous;
            step = Math.atan2(Math.sin(step), Math.cos(step));
            swept += step;
            previous = angle;
            worstRadiusError = Math.max(worstRadiusError, Math.abs(gapFrom(flight, drone) - standoff));
            speedSum += flight.speed();
            samples++;
        }
        double sweptDegrees = Math.abs(Math.toDegrees(swept));
        System.out.println(String.format(java.util.Locale.ROOT,
                "adr-0093 endeavour-orbit swept=%.0fdeg/min meanSpeed=%.1fm/s worstRadiusError=%.1fm status=%s",
                sweptDegrees, speedSum / samples, worstRadiusError, flight.autopilot().status()));
        assertEquals(AutopilotMode.ORBIT, flight.autopilot().mode(), flight.autopilot().toString());
        // Measured 96 degrees a minute at 5.1 m/s: her side thrust, which holds her on the circle, sets the pace.
        assertTrue(sweptDegrees > 75.0, "she went most of a quarter of the way round in a minute: " + sweptDegrees);
        assertTrue(speedSum / samples > 3.0, "and moved while she did: " + speedSum / samples + " m/s");
        assertTrue(worstRadiusError < 25.0, "near the circle all the while: " + worstRadiusError + " m off");
        assertTrue(Math.abs(flight.position().y() - height) < 5.0, "at the height she had: " + flight.position().y()
                + " against " + height);
    }

    private static boolean navSelected(Flight flight) {
        var observer = new dev.voidcraft.model.sensor.ObserverId(flight.helm().session().session());
        return flight.harness().navigableContacts.selected(observer).isPresent();
    }

    private static double angleAround(Flight flight, ScenarioShip centre) {
        WorldPoint c = flight.harness().world.frameOf(centre.key()).worldAnchor();
        WorldPoint here = flight.position();
        return Math.atan2(here.z() - c.z(), here.x() - c.x());
    }

    /**
     * ADR-0095: the clear space between her box and the drone's across the horizontal, which is what ORBIT's
     * standoff now holds; with no boxes, the distance between their anchors, as before.
     */
    private static double gapFrom(Flight flight, ScenarioShip centre) {
        var hulls = flight.harness().navigableContacts;
        var theirs = hulls.hullOf(centre.key());
        var hers = hulls.hullOf(flight.endeavour().key());
        WorldPoint c = theirs.map(dev.voidcraft.model.helm.HullBox::centre)
                .orElse(flight.harness().world.frameOf(centre.key()).worldAnchor());
        WorldPoint here = hers.map(dev.voidcraft.model.helm.HullBox::centre).orElse(flight.position());
        dev.voidcraft.model.space.WorldVector away = new dev.voidcraft.model.space.WorldVector(
                here.x() - c.x(), 0.0, here.z() - c.z());
        double gap = away.length();
        gap -= theirs.map(box -> box.reach(away)).orElse(0.0);
        gap -= hers.map(box -> box.reach(away.scaled(-1.0))).orElse(0.0);
        return gap;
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

    private static boolean arrived(Flight flight, WorldPoint waypoint) {
        return flight.autopilot().status() == AutopilotStatus.ARRIVED
                && distance(flight.position(), waypoint) <= AutopilotGuidanceBounds.TOLERANCE
                && flight.speed() < AutopilotGuidanceBounds.SPEED;
    }

    /** How far she is past the mark along the line she was sent down, zero short of it. */
    private static double past(WorldPoint at, WorldPoint mark, WorldVector along) {
        double horizontal = Math.hypot(along.x(), along.z());
        return Math.max(0.0, ((at.x() - mark.x()) * along.x() + (at.z() - mark.z()) * along.z()) / horizontal);
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Issue #283's arrival bar, restated so a change to the guidance's constants cannot move it. */
    private static final class AutopilotGuidanceBounds {
        static final double TOLERANCE = 3.0;
        static final double SPEED = 0.5;
    }

    /** The sandbox Endeavour in the air at her Helm, weighed and turned by her own blocks. */
    private record Flight(ScenarioHarness harness, ScenarioManager manager, ScenarioContext ctx,
            ScenarioShip endeavour, CrewSeat helm) {

        static Flight start() {
            return start(false);
        }

        /**
         * @param grounded whether the drone rests where it was built, as it rests on its pad in the real world,
         *     rather than falling under the gravity she flies against
         */
        static Flight start(boolean grounded) {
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
            // And turned as she really turns: her own blocks' inertia, not the fake plate's.
            harness.world.setMomentOfInertia(endeavour.key(), inertiaOfBlocks());
            harness.world.integrateRotation(true);
            harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
            if (grounded) {
                harness.world.anchor(ctx.ship(SandboxScenario.DRONE).key());
            }
            // In the air: none of the harness's stand-in for a pad's friction.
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
