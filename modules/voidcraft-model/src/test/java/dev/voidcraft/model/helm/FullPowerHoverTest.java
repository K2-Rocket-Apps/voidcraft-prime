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
 * ADR-0064 Amendment 1: hover's Up and Down at full power, the FINE hover beside it, and the braking both share.
 * A point-mass integration under gravity stands in for the engine, with a lift and a downward thrust ceiling, so the
 * law is checked as a ship flies it rather than one tick at a time.
 */
class FullPowerHoverTest {

    private static final AssistGains GAINS = AssistGains.STANDARD;
    private static final double G = AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    private static ShipKinematics at(DimensionKey dimension, double verticalSpeed) {
        return at(dimension, Rotation.IDENTITY, new WorldVector(0, verticalSpeed, 0));
    }

    private static ShipKinematics at(DimensionKey dimension, Rotation rotation, WorldVector velocity) {
        ShipFrame frame = new ShipFrame(dimension, new ModelPoint(8, 8, 8), new WorldPoint(0, 100, 0), rotation, 1.0);
        return new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL), frame,
                new MassProperties(1000.0, new ModelPoint(8, 8, 8)),
                new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000), velocity, WorldVector.ZERO,
                new TickStamp(10), 3L);
    }

    private static HelmIntent vertical(double stick) {
        return new HelmIntent(new ModelVector(0, stick, 0), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.HOVER, false);
    }

    private static AccelerationRequest ask(HelmIntent intent, ShipKinematics kinematics, double throttle,
            HoverVertical mode) {
        return ask(intent, kinematics, throttle, mode, Double.POSITIVE_INFINITY);
    }

    private static AccelerationRequest ask(HelmIntent intent, ShipKinematics kinematics, double throttle,
            HoverVertical mode, double liftCapacity) {
        return FlightController.demand(intent, kinematics, GAINS, Optional.empty(), throttle, mode, liftCapacity);
    }

    private static double supportUp(AccelerationRequest request, ShipKinematics kinematics) {
        return kinematics.frame().toWorld(request.supportMetresPerSecondSquared()).y();
    }

    private static Rotation pitched(double degrees) {
        return Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(degrees));
    }

    @Test
    @DisplayName("Up at full power asks for everything a lift can give, far beyond the 10 m/s climb")
    void fullUpAsksForEverything() {
        AccelerationRequest fromRest = ask(vertical(1), at(OVERWORLD, 0), 1.0, HoverVertical.FULL);
        assertEquals(G + FlightController.FULL_CLIMB_ACCELERATION, fromRest.supportMetresPerSecondSquared().y(), 1e-9);
        assertEquals(ModelVector.ZERO, fromRest.linearMetresPerSecondSquared(), "still support, not a maneuver");
        AccelerationRequest fast = ask(vertical(1), at(OVERWORLD, 120), 1.0, HoverVertical.FULL);
        assertEquals(G + FlightController.FULL_CLIMB_ACCELERATION, fast.supportMetresPerSecondSquared().y(), 1e-9,
                "climbing at 120 m/s she is still asked for everything");
        AccelerationRequest fine = ask(vertical(1), at(OVERWORLD, 10), 1.0, HoverVertical.FINE);
        assertEquals(G, fine.supportMetresPerSecondSquared().y(), 1e-9, "FINE holds her at its 10 m/s");
    }

    @Test
    @DisplayName("full power keeps 15 % of her measured lift in reserve for attitude, never below her weight")
    void fullPowerKeepsAttitudeHeadroom() {
        AccelerationRequest capped = ask(vertical(1), at(OVERWORLD, 0), 1.0, HoverVertical.FULL, 24.0);
        assertEquals(FlightController.LIFT_HEADROOM_SHARE * 24.0, capped.supportMetresPerSecondSquared().y(), 1e-9);
        AccelerationRequest brake = ask(vertical(0), at(OVERWORLD, -150), 1.0, HoverVertical.FULL, 24.0);
        assertEquals(FlightController.LIFT_HEADROOM_SHARE * 24.0, brake.supportMetresPerSecondSquared().y(), 1e-9,
                "braking a fast sink keeps it too");
        AccelerationRequest marginal = ask(vertical(1), at(OVERWORLD, 0), 1.0, HoverVertical.FULL, 11.0);
        assertEquals(G, marginal.supportMetresPerSecondSquared().y(), 1e-9, "a hull that only just hovers: her weight");
    }

    @Test
    @DisplayName("FINE is D9 and D10 unchanged: unbounded, never pointing down, and blind to lift capacity")
    void fineIsUnchanged() {
        double k = GAINS.dampingLinearPerSecond();
        for (double speed : new double[] {-150, -40, -10, 0, 3, 10, 36, 200}) {
            for (double stick : new double[] {-1, 0, 1}) {
                for (double capacity : new double[] {11.0, 24.0, Double.POSITIVE_INFINITY}) {
                    AccelerationRequest fine = ask(vertical(stick), at(OVERWORLD, speed), 1.0, HoverVertical.FINE,
                            capacity);
                    double lift = Math.max(0.0,
                            G + k * (stick * FlightController.HOVER_CLIMB_METRES_PER_SECOND - speed));
                    assertEquals(lift, fine.supportMetresPerSecondSquared().y(), 1e-9, speed + " " + stick);
                }
            }
        }
        AccelerationRequest space = ask(vertical(0), at(SPACE, 90), 1.0, HoverVertical.FINE, 1.0);
        assertEquals(-k * 90, space.supportMetresPerSecondSquared().y(), 1e-9,
                "FINE's space hold is unbounded as before");
    }

    @Test
    @DisplayName("the throttle scales the full-power climb's acceleration and its speed envelope")
    void throttleScalesFullPower() {
        AccelerationRequest tenth = ask(vertical(1), at(OVERWORLD, 0), 0.1, HoverVertical.FULL);
        assertEquals(G + 0.1 * FlightController.FULL_CLIMB_ACCELERATION, tenth.supportMetresPerSecondSquared().y(),
                1e-9);
        AccelerationRequest atEnvelope = ask(vertical(1),
                at(OVERWORLD, 0.1 * FlightController.FULL_CLIMB_METRES_PER_SECOND), 0.1, HoverVertical.FULL);
        assertEquals(G, atEnvelope.supportMetresPerSecondSquared().y(), 1e-9, "at a tenth of the envelope she holds");
        AccelerationRequest closed = ask(vertical(1), at(OVERWORLD, 0), 0.0, HoverVertical.FULL);
        assertEquals(G, closed.supportMetresPerSecondSquared().y(), 1e-9, "a closed throttle is a centred stick");
    }

    @Test
    @DisplayName("released after a fast climb, the hold brakes harder than gravity by pointing the support down")
    void releasedAfterAFastClimbBrakesDownward() {
        AccelerationRequest hold = ask(vertical(0), at(OVERWORLD, 200), 1.0, HoverVertical.FULL);
        assertEquals(G - FlightController.FULL_CLIMB_ACCELERATION, hold.supportMetresPerSecondSquared().y(), 1e-9,
                "bounded by the controller's ceiling");
        AccelerationRequest gentle = ask(vertical(0), at(OVERWORLD, 2), 1.0, HoverVertical.FULL);
        assertEquals(G - GAINS.dampingLinearPerSecond() * 2, gentle.supportMetresPerSecondSquared().y(), 1e-9,
                "and near the hold it is the same proportional altitude hold as before");
        AccelerationRequest pressedDown = ask(vertical(-1), at(OVERWORLD, 80), 1.0, HoverVertical.FULL);
        assertTrue(pressedDown.supportMetresPerSecondSquared().y() < 0.0, "Down held while climbing brakes too");
    }

    @Test
    @DisplayName("Down at full power is a free fall: a hull at rest or sinking is never pushed toward the ground")
    void fullDownNeverPushesDown() {
        AccelerationRequest landed = ask(vertical(-1), at(OVERWORLD, 0), 1.0, HoverVertical.FULL);
        assertEquals(ModelVector.ZERO, landed.supportMetresPerSecondSquared(), "at rest on a pad: no downward push");
        AccelerationRequest sinking = ask(vertical(-1), at(OVERWORLD, -60), 1.0, HoverVertical.FULL);
        assertEquals(ModelVector.ZERO, sinking.supportMetresPerSecondSquared(), "sinking: gravity alone");
        AccelerationRequest brake = ask(vertical(0), at(OVERWORLD, -150), 1.0, HoverVertical.FULL);
        assertEquals(G + FlightController.FULL_CLIMB_ACCELERATION, brake.supportMetresPerSecondSquared().y(), 1e-9,
                "and a fast sink is braked on her full lift");
        ShipKinematics inverted = at(OVERWORLD, pitched(150), new WorldVector(0, 80, 0));
        AccelerationRequest upsideDown = ask(vertical(0), inverted, 1.0, HoverVertical.FULL);
        assertTrue(supportUp(upsideDown, inverted) >= 0.0, "a hull far off upright is never asked to push down");
    }

    @Test
    @DisplayName("in space full power pushes both ways on the support, with no weight to carry")
    void spaceFullPower() {
        AccelerationRequest up = ask(vertical(1), at(SPACE, 0), 1.0, HoverVertical.FULL);
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION, up.supportMetresPerSecondSquared().y(), 1e-9);
        AccelerationRequest hold = ask(vertical(0), at(SPACE, 90), 1.0, HoverVertical.FULL);
        assertEquals(-FlightController.FULL_CLIMB_ACCELERATION, hold.supportMetresPerSecondSquared().y(), 1e-9);
        AccelerationRequest down = ask(vertical(-1), at(SPACE, 0), 1.0, HoverVertical.FULL);
        assertEquals(-FlightController.FULL_CLIMB_ACCELERATION, down.supportMetresPerSecondSquared().y(), 1e-9);
    }

    @Test
    @DisplayName("tilted past 3 degrees a full-power climb gives way, to her weight alone by 8 (envelope protection)")
    void tiltGivesTheClimbBack() {
        double[] degrees = {0.0, 2.9, 5.5, 8.0, 12.0};
        double[] extra = new double[degrees.length];
        for (int i = 0; i < degrees.length; i++) {
            ShipKinematics kinematics = at(OVERWORLD, pitched(degrees[i]), WorldVector.ZERO);
            extra[i] = supportUp(ask(vertical(1), kinematics, 1.0, HoverVertical.FULL), kinematics) - G;
        }
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION, extra[0], 1e-9, "level: everything");
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION, extra[1], 1e-6, "under 3 degrees: everything");
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION / 2, extra[2], 1e-6, "half way");
        assertEquals(0.0, extra[3], 1e-6, "at 8 degrees her weight alone: the lift engines keep a couple");
        assertEquals(0.0, extra[4], 1e-6, "and beyond");
    }

    @Test
    @DisplayName("tipping, the envelope gives way a second ahead; righting herself, she is judged as she is")
    void theEnvelopeLooksAhead() {
        Rotation tilt = pitched(2);
        ShipKinematics still = at(OVERWORLD, tilt, WorldVector.ZERO);
        double level = supportUp(ask(vertical(1), still, 1.0, HoverVertical.FULL), still) - G;
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION, level, 1e-6, "2 degrees and steady: everything");
        // Pitched 2 degrees about ship +X, turning at 0.05 rad/s one way tips her further, the other way rights her.
        double[] extra = new double[2];
        double[] signs = {1, -1};
        for (int i = 0; i < 2; i++) {
            ShipKinematics turning = new ShipKinematics(still.ship(), still.frame(), still.mass(),
                    still.momentOfInertia(), WorldVector.ZERO,
                    still.frame().toWorld(new ModelVector(0.05 * signs[i], 0, 0)), still.sourceTick(),
                    still.physTickIndex());
            extra[i] = supportUp(ask(vertical(1), turning, 1.0, HoverVertical.FULL), turning) - G;
        }
        double tipping = Math.min(extra[0], extra[1]);
        double righting = Math.max(extra[0], extra[1]);
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION, righting, 1e-6, "righting herself: everything");
        double predicted = Math.toDegrees(Math.toRadians(2) + 0.05 * FlightController.FULL_TILT_LOOKAHEAD_SECONDS);
        assertEquals(FlightController.FULL_CLIMB_ACCELERATION * (8.0 - predicted) / 5.0, tipping, 1e-6,
                "tipping: judged at " + predicted + " degrees, a second ahead");
    }

    @Test
    @DisplayName("tilted, a held key that opposes her motion still brakes at full power")
    void tiltNeverTakesAwayTheBrake() {
        ShipKinematics sinkingTilted = at(OVERWORLD, pitched(9), new WorldVector(0, -150, 0));
        AccelerationRequest pullOut = ask(vertical(1), sinkingTilted, 1.0, HoverVertical.FULL);
        assertEquals(G + FlightController.FULL_CLIMB_ACCELERATION, supportUp(pullOut, sinkingTilted), 1e-6,
                "Up held to pull out of a fast sink is not given away");
        ShipKinematics climbingTilted = at(OVERWORLD, pitched(9), new WorldVector(0, 150, 0));
        AccelerationRequest checkClimb = ask(vertical(-1), climbingTilted, 1.0, HoverVertical.FULL);
        assertEquals(G - FlightController.FULL_CLIMB_ACCELERATION, supportUp(checkClimb, climbingTilted), 1e-6,
                "nor Down held to stop a fast climb");
        AccelerationRequest released = ask(vertical(0), sinkingTilted, 1.0, HoverVertical.FULL);
        assertEquals(G + FlightController.FULL_CLIMB_ACCELERATION, supportUp(released, sinkingTilted), 1e-6,
                "nor the released hold");
    }

    @Test
    @DisplayName("on a slightly tilted hull the full-power climb stays on the world's vertical")
    void tiltedHullClimbsVertically() {
        ShipKinematics kinematics = at(OVERWORLD, pitched(2), WorldVector.ZERO);
        WorldVector world = kinematics.frame().toWorld(
                ask(vertical(1), kinematics, 1.0, HoverVertical.FULL).supportMetresPerSecondSquared());
        assertEquals(0.0, world.x(), 1e-9);
        assertEquals(0.0, world.z(), 1e-9);
        assertEquals(G + FlightController.FULL_CLIMB_ACCELERATION, world.y(), 1e-9);
    }

    /** A point mass under gravity, its support met up to a lift ceiling and a downward ceiling. */
    private static final class PointMass {
        double height = 100.0;
        double velocity = 0.0;
        double peakVelocity = 0.0;

        void fly(HelmIntent intent, HoverVertical mode, int ticks, double lift, double downward) {
            for (int tick = 0; tick < ticks; tick++) {
                AccelerationRequest ask = ask(intent, at(OVERWORLD, velocity), 1.0, mode, lift);
                double support = Math.max(-downward, Math.min(lift, ask.supportMetresPerSecondSquared().y()));
                velocity += (support - G) / 20.0;
                height += velocity / 20.0;
                peakVelocity = Math.max(peakVelocity, Math.abs(velocity));
            }
        }
    }

    @Test
    @DisplayName("an Endeavour-like lift climbs at full power, then the hold stops her and keeps her there")
    void flownClimbHoldsAfterRelease() {
        // About an Endeavour: 60 MN of lift on some 2,500 tonnes, 10 MN of dorsal mains pushing down.
        double lift = 24.0;
        double downward = 4.0;
        PointMass full = new PointMass();
        full.fly(vertical(1), HoverVertical.FULL, 200, lift, downward);
        assertTrue(full.velocity > 90.0, "ten seconds at full lift: " + full.velocity + " m/s, not 10");
        double released = full.height;
        full.fly(vertical(0), HoverVertical.FULL, 400, lift, downward);
        assertEquals(0.0, full.velocity, 0.5, "the hold stopped her climb");
        double expected = Math.pow(full.peakVelocity, 2) / (2 * (G + downward));
        assertTrue(full.height - released < expected * 1.2, "she braked on gravity and her dorsal mains");
        double settled = full.height;
        full.fly(vertical(0), HoverVertical.FULL, 200, lift, downward);
        assertEquals(settled, full.height, 0.5, "and then holds her altitude");
        full.fly(vertical(-1), HoverVertical.FULL, 100, lift, downward);
        assertEquals(-G * 5.0, full.velocity, 0.5, "Down at full power is five seconds of free fall");

        PointMass fine = new PointMass();
        fine.fly(vertical(1), HoverVertical.FINE, 200, lift, downward);
        assertEquals(FlightController.HOVER_CLIMB_METRES_PER_SECOND, fine.velocity, 0.1, "FINE is the 10 m/s hover");
        fine.fly(vertical(-1), HoverVertical.FINE, 300, lift, downward);
        assertEquals(-FlightController.HOVER_CLIMB_METRES_PER_SECOND, fine.velocity, 0.1, "and sinks at 10 m/s");
    }

    @Test
    @DisplayName("a hull with no downward thrust still stops a full-power climb, on gravity alone")
    void noDownwardThrustStillStops() {
        PointMass ship = new PointMass();
        ship.fly(vertical(1), HoverVertical.FULL, 100, 24.0, 0.0);
        ship.fly(vertical(0), HoverVertical.FULL, 600, 24.0, 0.0);
        assertEquals(0.0, ship.velocity, 0.5);
        double settled = ship.height;
        ship.fly(vertical(0), HoverVertical.FULL, 100, 24.0, 0.0);
        assertEquals(settled, ship.height, 0.5);
    }
}
