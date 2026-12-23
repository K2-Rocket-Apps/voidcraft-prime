package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The autopilot's guidance law, flown closed-loop through {@link FlightController} on a point-mass
 * hull under gravity (Issue #283, ADR-0077).
 *
 * <p>The hull here is deliberately crude — a mass that takes whatever acceleration the demand asks,
 * capped at what its thrusters can give, turning only in yaw — because what is under test is the
 * law, not the allocator: that the stick it moves brings her to a point and stops her there without
 * ringing, that it turns her onto her course, that the throttle limits it, and that it never asks
 * the stick for more than a pilot's keys can. The allocator and a real hull are the Endeavour
 * scenario test's job ({@code EndeavourAutopilotTest}).
 */
class AutopilotGuidanceTest {

    private static final AssistGains GAINS = AssistGains.STANDARD;
    /** One physics step, as the fake engine and Valkyrien Skies both take one. */
    private static final double STEP_SECONDS = 1.0 / 60.0;

    /** A point-mass hull that turns only in yaw, with a cap on how hard her thrusters push. */
    private static final class Hull {
        WorldPoint position;
        WorldVector velocity = WorldVector.ZERO;
        double yaw;
        double yawRate;
        final double maxManeuver;
        /** How hard the guidance is told she can brake; her full maneuver unless a test says otherwise. */
        double brakingCapacity = Double.NaN;
        double worstStick;

        Hull(WorldPoint position, double yawRadians, double maxManeuverMetresPerSecondSquared) {
            this.position = position;
            this.yaw = yawRadians;
            this.maxManeuver = maxManeuverMetresPerSecondSquared;
        }

        ShipFrame frame() {
            return new ShipFrame(new DimensionKey("minecraft", "overworld"), ModelPoint.ORIGIN, position,
                    Rotation.ofAxisAngle(0, 1, 0, yaw), 1.0);
        }

        ShipKinematics kinematics() {
            return new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL), frame(),
                    new MassProperties(1000.0, ModelPoint.ORIGIN),
                    new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                    velocity, new WorldVector(0, yawRate, 0), new TickStamp(1), 1L);
        }

        AutopilotGuidance.Steer fly(AutopilotGuidance.Leg leg, HelmThrottle throttle) {
            AutopilotGuidance.Steer steer =
                    AutopilotGuidance.steer(leg, frame(), velocity, throttle,
                            Double.isNaN(brakingCapacity) ? maxManeuver : brakingCapacity, GAINS);
            HelmIntent intent = steer.intent();
            worstStick = Math.max(worstStick, Math.max(Math.abs(intent.translation().x()),
                    Math.max(Math.abs(intent.translation().y()), Math.abs(intent.translation().z()))));
            AccelerationRequest demand = FlightController.demand(
                    intent, kinematics(), GAINS, Optional.empty(), throttle.fraction());
            ModelVector maneuver = demand.linearMetresPerSecondSquared();
            double asked = maneuver.length();
            if (asked > maxManeuver) {
                maneuver = maneuver.scaled(maxManeuver / asked);
            }
            WorldVector push = frame().toWorld(maneuver.plus(demand.supportMetresPerSecondSquared()));
            WorldVector gravity = new WorldVector(0, -AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED, 0);
            velocity = velocity.plus(push.plus(gravity).scaled(STEP_SECONDS));
            position = position.plus(velocity.scaled(STEP_SECONDS));
            yawRate += demand.angularRadiansPerSecondSquared().y() * STEP_SECONDS;
            yaw += yawRate * STEP_SECONDS;
            return steer;
        }

        /** Compass heading of her bow, the Helm's convention. */
        double headingDegrees() {
            return WaypointGeometry.compassBearingDegrees(frame().toWorld(FlightController.FORWARD)).orElseThrow();
        }
    }

    /**
     * ADR-0181, found live at Luna: a hull with strong engines aft and weak reverse thrusters, told to be at a point
     * 2,000 m ahead in 90 s. Braked to stop on it (a GOTO), her speed is held to the braking curve on her reverse
     * thrusters and she is not there in time; paced to pass it, she is there early and still near it at the time.
     */
    @Test
    @DisplayName("ADR-0181: a point to pass by a time is reached in time on weak reverse thrust, where a stop on it is"
            + " late, and she is still near it when the time comes")
    void aPassIsPacedToItsTimeNotBrakedToAStop() {
        WorldPoint point = new WorldPoint(0, 100, 2_000);
        double seconds = 90;
        double stopAt = Double.NaN;
        double passAt = Double.NaN;
        double passFastest = 0;
        double atDeadline = Double.NaN;
        Hull stop = new Hull(new WorldPoint(0, 100, 0), 0.0, 4.0);
        stop.brakingCapacity = 0.12;
        Hull pass = new Hull(new WorldPoint(0, 100, 0), 0.0, 4.0);
        pass.brakingCapacity = 0.12;
        AutopilotGuidance.Leg goTo = new AutopilotGuidance.Leg(point, WorldVector.ZERO, Optional.empty(), true, 100);
        int steps = (int) Math.round(seconds * 60);
        for (int step = 0; step <= 2 * steps; step++) {
            double left = seconds - step * STEP_SECONDS;
            AutopilotGuidance.Leg leg = new AutopilotGuidance.Leg(point, WorldVector.ZERO, Optional.empty(), true,
                    100, java.util.OptionalDouble.of(left));
            stop.fly(goTo, HelmThrottle.FULL);
            pass.fly(leg, HelmThrottle.FULL);
            passFastest = Math.max(passFastest, pass.velocity.length());
            if (step == steps) { atDeadline = pass.position.distanceTo(point); }
            if (Double.isNaN(stopAt) && stop.position.distanceTo(point) < 50) { stopAt = step * STEP_SECONDS; }
            if (Double.isNaN(passAt) && pass.position.distanceTo(point) < 50) { passAt = step * STEP_SECONDS; }
        }
        assertTrue(passAt <= seconds, "the pass is there in time: " + passAt + " s");
        assertTrue(Double.isNaN(stopAt) || stopAt > seconds, "a stop braked on 0.12 m/s^2 is late: " + stopAt + " s");
        assertTrue(passFastest <= 100.0 + 1e-6, "never over the cruise: " + passFastest);
        assertTrue(atDeadline < 150, "and is still near it when the time comes: " + atDeadline + " m");
        assertTrue(pass.worstStick <= 1.0, "never more stick than a key has");
    }

    @Test
    @DisplayName("ADR-0181: a pass 40 degrees off her bow trims inside the main engines' cone and turns her onto it,"
            + " where a stop on the same point asks for thrust far across her bow")
    void aPassKeepsItsThrustInsideTheMainEnginesCone() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 4.0);
        WorldPoint point = new WorldPoint(-Math.sin(Math.toRadians(40)) * 3_000, 100,
                Math.cos(Math.toRadians(40)) * 3_000);
        AutopilotGuidance.Leg pass = new AutopilotGuidance.Leg(point, WorldVector.ZERO, Optional.empty(), true, 100,
                java.util.OptionalDouble.of(60));
        AutopilotGuidance.Leg stop = new AutopilotGuidance.Leg(point, WorldVector.ZERO, Optional.empty(), true, 100);
        HelmIntent passed = AutopilotGuidance.steer(pass, hull.frame(), WorldVector.ZERO, HelmThrottle.FULL,
                4.0, GAINS).intent();
        HelmIntent stopped = AutopilotGuidance.steer(stop, hull.frame(), WorldVector.ZERO, HelmThrottle.FULL,
                4.0, GAINS).intent();
        double cone = Math.tan(AutopilotGuidance.PASS_TRIM_RADIANS) * Math.abs(passed.translation().z()) + 1e-9;
        assertTrue(Math.abs(passed.translation().x()) <= cone, "trim inside the cone: " + passed.translation());
        assertTrue(passed.translation().z() > 0.5, "and a burn along her bow: " + passed.translation());
        assertTrue(Math.abs(passed.rotation().y()) > 0.0, "while she turns onto it: " + passed.rotation());
        assertTrue(Math.abs(stopped.translation().x()) > Math.tan(Math.toRadians(15)) * stopped.translation().z(),
                "the stop asks for thrust outside a 15 degree cone: " + stopped.translation());
    }

    @Test
    @DisplayName("ADR-0181: the pass speed is the distance over the time left, early by a quarter, within the cruise")
    void passSpeedIsPacedEarly() {
        assertEquals(2_000 / 67.5, AutopilotGuidance.passSpeed(2_000, 100, 90), 1e-9);
        assertEquals(100, AutopilotGuidance.passSpeed(20_000, 100, 90), 1e-9, "capped at the cruise");
        assertEquals(30, AutopilotGuidance.passSpeed(30, 100, -5), 1e-9, "overdue: closed over a second");
        assertEquals(0, AutopilotGuidance.passSpeed(0, 100, 40), 1e-9, "there: she waits");
    }

    @Test
    @DisplayName("a waypoint sixty metres ahead: she arrives within 3 m and 0.5 m/s, stays, and never overshoots it")
    void arrivesAndStopsWithoutOvershoot() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 6.0);
        WorldPoint waypoint = new WorldPoint(0, 100, 60);
        AutopilotGuidance.Leg leg = AutopilotGuidance.Leg.toPoint(waypoint);
        double furthest = 0.0;
        int arrivedAt = -1;
        for (int step = 0; step < 60 * 60; step++) {
            AutopilotGuidance.Steer steer = hull.fly(leg, HelmThrottle.FULL);
            furthest = Math.max(furthest, hull.position.z());
            if (arrivedAt < 0 && steer.withinTolerance()) {
                arrivedAt = step;
            }
        }
        assertTrue(arrivedAt > 0, "she arrived");
        assertTrue(hull.position.distanceTo(waypoint) < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES,
                "and is still there a minute on: " + hull.position);
        assertTrue(hull.velocity.length() < AutopilotGuidance.ARRIVAL_SPEED_METRES_PER_SECOND,
                "stopped: " + hull.velocity);
        assertTrue(furthest - waypoint.z() < 1.0, "never more than a metre past it: " + (furthest - waypoint.z()));
        assertEquals(100.0, hull.position.y(), 0.5, "at her own altitude throughout");
        assertTrue(hull.worstStick <= 1.0, "never more stick than a key has");
    }

    @Test
    @DisplayName("a waypoint off her starboard beam: she turns her bow onto it on the way, and arrives")
    void turnsOntoTheCourse() {
        // Bow along world +Z (heading 0); the waypoint is due west of her... heading 90.
        Hull hull = new Hull(new WorldPoint(0, 80, 0), 0.0, 6.0);
        WorldPoint waypoint = new WorldPoint(-200, 80, 0);
        AutopilotGuidance.Leg leg = AutopilotGuidance.Leg.toPoint(waypoint);
        double bearing = WaypointGeometry.bearingDegrees(hull.frame(), waypoint).orElseThrow();
        assertEquals(90.0, bearing, 1e-9, "west is ninety in the Helm's convention");
        double headingWhenHalfway = Double.NaN;
        double headingOnFinals = Double.NaN;
        for (int step = 0; step < 60 * 90; step++) {
            hull.fly(leg, HelmThrottle.FULL);
            if (Double.isNaN(headingWhenHalfway) && hull.position.x() < -100) {
                headingWhenHalfway = hull.headingDegrees();
            }
            if (Double.isNaN(headingOnFinals) && hull.position.distanceTo(waypoint) < 30) {
                headingOnFinals = hull.headingDegrees();
            }
        }
        assertTrue(headingWhenHalfway > 30.0 && headingWhenHalfway <= 95.0,
                "turning to starboard onto the course by halfway: " + headingWhenHalfway);
        assertEquals(90.0, headingOnFinals, 5.0, "bow on the course by her final thirty metres");
        assertTrue(hull.position.distanceTo(waypoint) < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES,
                "and arrived: " + hull.position);
    }

    @Test
    @DisplayName("a waypoint thirty metres up: she climbs no faster than a held Up key and stops on it")
    void climbsNoFasterThanUp() {
        Hull hull = new Hull(new WorldPoint(5, 70, 5), 0.0, 6.0);
        WorldPoint waypoint = new WorldPoint(5, 100, 5);
        double fastest = 0.0;
        for (int step = 0; step < 60 * 60; step++) {
            hull.fly(AutopilotGuidance.Leg.toPoint(waypoint), HelmThrottle.FULL);
            fastest = Math.max(fastest, hull.velocity.y());
        }
        assertTrue(fastest <= FlightController.HOVER_CLIMB_METRES_PER_SECOND + 0.5, "climb " + fastest);
        assertTrue(hull.position.distanceTo(waypoint) < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES, "" + hull.position);
        assertTrue(hull.position.y() - waypoint.y() < 1.0, "and never climbs past it: " + hull.position.y());
    }

    @Test
    @DisplayName("at ten per cent throttle the stick it moves asks for a tenth, and she still arrives")
    void throttleLimitsTheAutopilot() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 6.0);
        WorldPoint waypoint = new WorldPoint(0, 100, 60);
        HelmThrottle tenth = new HelmThrottle(100);
        double hardest = 0.0;
        for (int step = 0; step < 60 * 120; step++) {
            AutopilotGuidance.Steer steer = hull.fly(AutopilotGuidance.Leg.toPoint(waypoint), tenth);
            AccelerationRequest demand = FlightController.demand(
                    steer.intent(), hull.kinematics(), GAINS, Optional.empty(), tenth.fraction());
            hardest = Math.max(hardest, demand.linearMetresPerSecondSquared().length());
        }
        assertTrue(hardest <= 0.1 * GAINS.stickLinearMetresPerSecondSquared() * Math.sqrt(2) + 1e-9,
                "never more than a tenth of a key: " + hardest);
        assertTrue(hull.position.distanceTo(waypoint) < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES, "" + hull.position);
    }

    @Test
    @DisplayName("a closed throttle centres the stick: the autopilot asks for nothing a closed lever would not")
    void closedThrottleCentres() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 6.0);
        AutopilotGuidance.Steer steer = AutopilotGuidance.steer(
                AutopilotGuidance.Leg.toPoint(new WorldPoint(0, 90, 60)),
                hull.frame(), WorldVector.ZERO, new HelmThrottle(0), 1.0, GAINS);
        assertEquals(ModelVector.ZERO, steer.intent().translation());
        assertEquals(ModelVector.ZERO, steer.intent().rotation());
        assertTrue(steer.intent().assists().hover(), "weight still carried");
    }

    @Test
    @DisplayName("following a moving point, she matches its velocity and keeps station on it")
    void followsAMovingPoint() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 6.0);
        WorldVector drift = new WorldVector(4.0, 0.0, 3.0);
        WorldPoint moving = new WorldPoint(40, 100, -30);
        for (int step = 0; step < 60 * 90; step++) {
            moving = moving.plus(drift.scaled(STEP_SECONDS));
            hull.fly(new AutopilotGuidance.Leg(moving, drift, Optional.empty(), false), HelmThrottle.FULL);
        }
        assertTrue(hull.position.distanceTo(moving) < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES,
                "on station: " + hull.position.distanceTo(moving) + " m");
        assertTrue(hull.velocity.minus(drift).length() < AutopilotGuidance.ARRIVAL_SPEED_METRES_PER_SECOND,
                "matching its velocity: " + hull.velocity);
    }

    @Test
    @DisplayName("a weak ship brakes sooner: the measured share of the maneuver shortens the braking curve")
    void aWeakShipBrakesSooner() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 1.5);
        WorldPoint waypoint = new WorldPoint(0, 100, 150);
        double furthest = 0.0;
        for (int step = 0; step < 60 * 150; step++) {
            hull.fly(AutopilotGuidance.Leg.toPoint(waypoint), HelmThrottle.FULL);
            furthest = Math.max(furthest, hull.position.z());
        }
        assertTrue(furthest - waypoint.z() < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES,
                "a ship that can only give 1.5 m/s² still stops within tolerance: " + (furthest - waypoint.z()));
        assertTrue(hull.position.distanceTo(waypoint) < AutopilotGuidance.ARRIVAL_TOLERANCE_METRES, "" + hull.position);
    }

    @Test
    @DisplayName("the arrival telemetry: distance, closing speed and an ETA that reads zero on arrival")
    void telemetry() {
        Hull hull = new Hull(new WorldPoint(0, 100, 0), 0.0, 6.0);
        hull.velocity = new WorldVector(0, 0, 10);
        AutopilotGuidance.Steer steer = AutopilotGuidance.steer(
                AutopilotGuidance.Leg.toPoint(new WorldPoint(0, 100, 50)),
                hull.frame(), hull.velocity, HelmThrottle.FULL, 1.0, GAINS);
        assertEquals(50.0, steer.distanceMetres(), 1e-9);
        assertEquals(10.0, steer.closingMetresPerSecond(), 1e-9);
        assertEquals(5.0, steer.etaSeconds().orElseThrow(), 1e-9);
        AutopilotGuidance.Steer there = AutopilotGuidance.steer(
                AutopilotGuidance.Leg.toPoint(new WorldPoint(0, 101, 1)),
                hull.frame(), WorldVector.ZERO, HelmThrottle.FULL, 1.0, GAINS);
        assertTrue(there.withinTolerance());
        assertEquals(0.0, there.etaSeconds().orElseThrow(), 1e-12);
    }
}
