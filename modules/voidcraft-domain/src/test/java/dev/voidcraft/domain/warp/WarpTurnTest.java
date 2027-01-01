package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.physics.Wrench;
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
import dev.voidcraft.model.warp.WarpHeading;
import org.junit.jupiter.api.Test;

class WarpTurnTest {

    /** A long hull: hard to yaw and pitch, easy to roll. */
    private static final double[] INERTIA = {9.0e9, 9.5e9, 1.2e9};

    /** A free body flown by the torque alone, stepped as the physics thread does: three steps a tick, a tick late. */
    private static final class Hull {
        private Rotation at = Rotation.IDENTITY;
        private WorldVector spin = new WorldVector(0, 0, 0);
        private ShipKinematics seen = now();
        private double mostBank;

        ShipKinematics now() {
            return new ShipKinematics(new ShipHandle(new ShipKey(1), new ShipEpoch(1)),
                    new ShipFrame(new DimensionKey("voidcraft", "space"), new ModelPoint(0, 0, 0),
                            new WorldPoint(0, 100, 0), at, 1.0),
                    new MassProperties(1.0e7, new ModelPoint(0, 0, 0)),
                    InertiaTensor.rowMajor(INERTIA[0], 0, 0, 0, INERTIA[1], 0, 0, 0, INERTIA[2]),
                    new WorldVector(0, 0, 0), spin, new TickStamp(1), 1);
        }

        void fly(WarpTurn turn, long tick) {
            Wrench push = turn.torque(seen, tick);
            seen = now();
            for (int i = 0; i < 3; i++) {
                double dt = 1 / 60.0;
                ModelVector t = push.torqueNewtonMetres();
                WorldVector a = at.rotate(new ModelVector(t.x() / INERTIA[0], t.y() / INERTIA[1], t.z() / INERTIA[2]));
                spin = spin.plus(a.scaled(dt));
                double rate = spin.length();
                if (rate > 1e-9) {
                    Rotation step = Rotation.ofAxisAngle(spin.x() / rate, spin.y() / rate, spin.z() / rate, rate * dt);
                    at = Rotation.normalized(
                            step.w() * at.x() + step.x() * at.w() + step.y() * at.z() - step.z() * at.y(),
                            step.w() * at.y() - step.x() * at.z() + step.y() * at.w() + step.z() * at.x(),
                            step.w() * at.z() + step.x() * at.y() - step.y() * at.x() + step.z() * at.w(),
                            step.w() * at.w() - step.x() * at.x() - step.y() * at.y() - step.z() * at.z());
                }
            }
            mostBank = Math.max(mostBank, Math.abs(bank()));
        }

        /** How far her starboard side is down, degrees. */
        double bank() {
            return Math.toDegrees(Math.asin(at.rotate(new ModelVector(1, 0, 0)).y()));
        }

        double yaw() {
            return WarpHeading.yawDegrees(at);
        }
    }

    @Test
    void theCurveStartsAndEndsAtRestOnItsMarks() {
        WarpTurn turn = WarpTurn.onto(170, 0, -100, 40, 200, 10);
        assertEquals(90, turn.turn(), 1e-9, "the short way round, through the south");
        assertEquals(170, turn.yawAt(40), 1e-9);
        assertEquals(0, turn.rateAt(40), 1e-9);
        assertEquals(260, turn.yawAt(240), 1e-9);
        assertEquals(0, turn.rateAt(240), 1e-9);
        assertEquals(-100, turn.lane(), 1e-9);
        assertFalse(turn.over(239));
        assertTrue(turn.over(240));
    }

    @Test
    void aSwingBegunWhileTurningKeepsTheRateSheHas() {
        WarpTurn turn = WarpTurn.onto(0, 12, 90, 0, 200, 10);
        assertEquals(12, turn.rateAt(0), 1e-9);
        assertEquals(12 / 20.0, turn.yawAt(1) - turn.yawAt(0), 0.01);
        assertEquals(90, turn.yawAt(200), 1e-9);
        assertEquals(0, turn.rateAt(200), 1e-9);
    }

    @Test
    void theRateIsTheCurvesOwnSlope() {
        WarpTurn turn = WarpTurn.onto(20, -6, 150, 0, 160, 10);
        for (long t = 1; t < 160; t++) {
            assertEquals((turn.yawAt(t + 1) - turn.yawAt(t - 1)) * 10, turn.rateAt(t), 0.05);
            assertEquals((turn.rateAt(t + 1) - turn.rateAt(t - 1)) * 10, turn.accelerationAt(t), 0.05);
        }
    }

    @Test
    void theFieldTurnsAHullHalfRoundLeaningIntoItAndLeavesHerLevel() {
        Hull hull = new Hull();
        WarpTurn turn = WarpTurn.onto(0, 0, 179, 0, 300, 10);
        double leanInTheMiddle = 0;
        for (long t = 0; t < 330; t++) {
            hull.fly(turn, t);
            if (t == 150) {
                leanInTheMiddle = hull.bank();
            }
            double off = WarpHeading.turnDegrees(hull.yaw(), WarpHeading.turnDegrees(0, turn.yawAt(t)));
            assertTrue(Math.abs(off) < 4, "she keeps to the curve: " + off + " off at tick " + t);
        }
        assertEquals(10, leanInTheMiddle, 1.5, "starboard side down in a turn to starboard");
        assertTrue(hull.mostBank < 12, "and never much further: " + hull.mostBank);
        assertEquals(0, hull.bank(), 0.3);
        assertTrue(WarpTurn.linedUp(hull.now(), 179), "on her lane and still, at " + hull.yaw());
    }

    @Test
    void aBowPointingDownTheLaneIsNotReadyWhenTheDeckIsVertical() {
        Hull hull = new Hull();
        hull.at = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(90));
        assertFalse(WarpTurn.linedUp(hull.now(), 0));
    }

    @Test
    void rollingAndPitchingAreTurningEvenWithoutYaw() {
        Hull hull = new Hull();
        hull.spin = new WorldVector(0, 0, Math.toRadians(20));
        assertFalse(WarpTurn.linedUp(hull.now(), 0));
        hull.spin = new WorldVector(Math.toRadians(-20), 0, 0);
        assertFalse(WarpTurn.linedUp(hull.now(), 0));
    }

    @Test
    void aHullOnHerSideIsBroughtLevelGentlyAsSheTurns() {
        Hull hull = new Hull();
        hull.at = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(90));
        hull.seen = hull.now();
        assertEquals(90, WarpTurn.tiltDegrees(hull.at), 1e-6);
        int ticks = WarpTurn.ticksFor(90, 15, 10_000);
        WarpTurn turn = WarpTurn.onto(hull.yaw(), 0, 60, 0, ticks, 10).levelling(hull.at);
        double fastest = 0;
        double before = 90;
        for (long t = 0; t < ticks + 40; t++) {
            hull.fly(turn, t);
            double tilt = WarpTurn.tiltDegrees(hull.at);
            fastest = Math.max(fastest, Math.abs(tilt - before) * 20);
            before = tilt;
        }
        assertTrue(fastest < 30, "never thrown upright: " + fastest + " degrees a second");
        assertEquals(0, before, 0.5);
        assertTrue(WarpTurn.linedUp(hull.now(), 60), "and on her lane, at " + hull.yaw());
    }

    @Test
    void anEmergencySwingIsDoneInsideTheSpinUp() {
        Hull hull = new Hull();
        WarpTurn turn = WarpTurn.onto(0, 0, -178, 0, WarpTurn.HARD_TICKS, 10);
        for (long t = 0; t < 60; t++) {
            hull.fly(turn, t);
        }
        assertEquals(0, WarpHeading.turnDegrees(hull.yaw(), -178), 3);
    }

    @Test
    void aWarpCalledOffStopsHerTurnWhereItLeavesHer() {
        Hull hull = new Hull();
        WarpTurn turn = WarpTurn.onto(0, 0, 170, 0, 260, 10);
        for (long t = 0; t < 130; t++) {
            hull.fly(turn, t);
        }
        WarpTurn stop = WarpTurn.braking(hull.yaw(), WarpTurn.yawRate(hull.now()), 130, 10);
        long t = 130;
        while (!stop.stopped(hull.now(), t)) {
            hull.fly(stop, t++);
        }
        assertTrue(t < 130 + 80, "she is let go within four seconds: " + (t - 130) + " ticks");
        assertEquals(0, WarpTurn.yawRate(hull.now()), 0.3, "and only once she has stopped");
        assertEquals(0, hull.bank(), 0.6);
        assertTrue(hull.yaw() > 85 && hull.yaw() < 115, "she coasts a little past the middle: " + hull.yaw());
    }

    @Test
    void aSmallTurnAndAShortChargeAreQuicker() {
        assertEquals(300, WarpTurn.ticksFor(180, 15, 10_000));
        assertTrue(WarpTurn.ticksFor(45, 15, 10_000) == 150);
        assertTrue(WarpTurn.ticksFor(180, 15, 150) == 135);
        assertTrue(WarpTurn.ticksFor(180, 15, 0) >= 60, "never a snap");
        assertTrue(WarpTurn.ticksFor(0.5, 15, 0) >= WarpTurn.SHORTEST_TICKS);
    }
}
