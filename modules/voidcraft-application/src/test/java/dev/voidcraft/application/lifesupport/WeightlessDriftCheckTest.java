package dev.voidcraft.application.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107 D6: the server's check that a weightless player who touches nothing keeps drifting
 * along a straight line, because movement is the client's and a modified client could otherwise
 * fly anywhere in space.
 */
class WeightlessDriftCheckTest {

    private static WorldPoint at(double x) {
        return new WorldPoint(x, 64, 0);
    }

    /** Free ticks along x from {@code start} at {@code perTick}, starting at tick {@code from}. */
    private static WeightlessDriftCheck.Verdict drift(WeightlessDriftCheck check, double start, double perTick,
            long from, int ticks) {
        WeightlessDriftCheck.Verdict last = WeightlessDriftCheck.Verdict.OK;
        for (int i = 0; i < ticks; i++) {
            last = check.observe(at(start + perTick * i), true, from + i);
            if (last == WeightlessDriftCheck.Verdict.REWIND) {
                return last;
            }
        }
        return last;
    }

    @Test
    @DisplayName("an honest drift at any steady speed is never questioned")
    void honestDrift() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        assertEquals(WeightlessDriftCheck.Verdict.OK, drift(check, 0.2, 0.2, 1, 2000));
        assertEquals(0, check.violations());
    }

    @Test
    @DisplayName("packets that arrive two to a tick or none in a tick average out and are not a violation")
    void batchedPacketsAreTolerated() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        double x = 0;
        for (int tick = 1; tick <= 400; tick++) {
            // Every third tick the packet is late, and the next one carries two ticks of movement.
            if (tick % 3 != 0) {
                x = 0.3 * tick;
            }
            assertEquals(WeightlessDriftCheck.Verdict.OK, check.observe(at(x), true, tick));
        }
    }

    @Test
    @DisplayName("thrusting with nothing to push off is rewound after three strikes")
    void thrustIsRewound() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        double x = 0;
        double v = 0.1;
        WeightlessDriftCheck.Verdict verdict = WeightlessDriftCheck.Verdict.OK;
        int tick = 1;
        for (; tick < 400 && verdict != WeightlessDriftCheck.Verdict.REWIND; tick++) {
            v += 0.02; // a modified client's constant thrust: 8 m/s² of free acceleration
            x += v;
            verdict = check.observe(at(x), true, tick);
        }
        assertEquals(WeightlessDriftCheck.Verdict.REWIND, verdict);
        assertTrue(tick < 200, "caught within ten seconds, at tick " + tick);
        assertTrue(check.rewindTo().x() < x, "rewound to the line, behind where the cheat got to");
    }

    @Test
    @DisplayName("a server-sent impulse — a hit, an explosion, a decompression gust — is the new line")
    void serverImpulseIsTheNewLine() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        drift(check, 0.1, 0.1, 1, 40);
        check.impulse(at(4.0), new dev.voidcraft.model.space.WorldVector(1.0, 0, 0), 40);
        assertEquals(WeightlessDriftCheck.Verdict.OK, drift(check, 5.0, 1.0, 41, 400));
        assertEquals(0, check.violations());
    }

    @Test
    @DisplayName("a velocity change the server never sent is not adopted after the strike, so it is rewound")
    void unexplainedChangeIsNotAdopted() {
        // A review found the first design re-settled on whatever line the player was on after a
        // strike, so a client could set any velocity twice in ten seconds and never be rewound.
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        drift(check, 0.1, 0.1, 1, 40);
        assertEquals(WeightlessDriftCheck.Verdict.REWIND, drift(check, 5.0, 1.0, 41, 400));
        assertEquals(0.1, check.referenceVelocity().x(), 1e-9, "the line kept is the last legitimate one");
    }

    @Test
    @DisplayName("a stall at a window's end waits for the next movement rather than being judged or skipped")
    void stallAtWindowEndWaits() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        double x = 0;
        for (int tick = 1; tick <= 400; tick++) {
            boolean stalled = tick % 60 >= 35 && tick % 60 < 45; // ten ticks of no packets, then catch-up
            if (!stalled) {
                x = 0.5 * tick;
            }
            assertEquals(WeightlessDriftCheck.Verdict.OK, check.observe(at(x), true, tick), "tick " + tick);
        }
        assertEquals(0, check.violations());
    }

    @Test
    @DisplayName("touching something resets the line: pushing off a hull is not a cheat")
    void contactResets() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        for (int round = 0; round < 20; round++) {
            long t0 = round * 30L;
            check.observe(at(round * 10.0), false, t0);
            // Each round leaves contact at a different speed.
            assertEquals(WeightlessDriftCheck.Verdict.OK,
                    drift(check, round * 10.0 + 0.05 * (round + 1), 0.05 * (round + 1), t0 + 1, 29));
        }
        assertEquals(0, check.violations());
    }

    @Test
    @DisplayName("server impulses never strike, however many and however large")
    void impulsesNeverStrike() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        check.observe(at(0), false, 0);
        long tick = 1;
        double x = 0;
        double v = 0.1;
        for (int impulse = 0; impulse < 10; impulse++) {
            v += 0.5;
            check.impulse(at(x), new dev.voidcraft.model.space.WorldVector(v, 0, 0), tick);
            for (int i = 0; i < 100; i++) {
                x += v;
                assertEquals(WeightlessDriftCheck.Verdict.OK, check.observe(at(x), true, tick++));
            }
        }
        assertEquals(0, check.violations());
    }

    /**
     * Slice 3 (ADR-0109 D10): the server can accelerate a player it is already tracking, and the check keeps judging
     * them against the line that acceleration makes.
     */
    @Nested
    @DisplayName("a server acceleration is part of the line")
    class Acceleration {

        private final WorldVector push = IonCurrent.accelerationPerTick(12_345L);

        /** Where an honest player who follows exactly the velocities told would be: the line itself. */
        private WorldPoint ghost = at(0);
        private WorldPoint ghostWhenRewound;
        private WorldPoint rewoundTo;

        private WorldPoint place(WorldPoint from, WorldVector by) {
            return from.plus(by);
        }

        /** Free ticks of a player the server pushes every tick and who follows exactly what it is told. */
        private WeightlessDriftCheck.Verdict follow(WeightlessDriftCheck check, WorldPoint[] position,
                WorldVector[] velocity, WorldVector extraThrust, long from, int ticks, boolean tellTheCheck) {
            WeightlessDriftCheck.Verdict last = WeightlessDriftCheck.Verdict.OK;
            for (int i = 0; i < ticks; i++) {
                long tick = from + i;
                position[0] = place(position[0], velocity[0].plus(extraThrust));
                ghost = place(ghost, velocity[0]);
                last = check.observe(position[0], true, tick);
                if (last == WeightlessDriftCheck.Verdict.REWIND) {
                    ghostWhenRewound = ghost;
                    rewoundTo = check.rewindTo();
                    position[0] = check.rewindTo();
                    velocity[0] = check.referenceVelocity();
                    return last;
                }
                if (tellTheCheck) {
                    velocity[0] = check.accelerate(push, tick).orElseThrow();
                } else {
                    velocity[0] = velocity[0].plus(push);
                }
            }
            return last;
        }

        private WeightlessDriftCheck settled(WorldPoint[] position, WorldVector[] velocity) {
            WeightlessDriftCheck check = new WeightlessDriftCheck();
            check.observe(position[0], false, 0);
            // A player at rest waits up to three windows for their line to be known, so the fixture lets it be.
            for (int tick = 1; tick <= 65; tick++) {
                position[0] = place(position[0], velocity[0]);
                ghost = position[0];
                check.observe(position[0], true, tick);
            }
            return check;
        }

        @Test
        @DisplayName("a check told a zero acceleration every tick judges exactly as one never told anything, over "
                + "5,000 random streams")
        void zeroIsNothing() {
            Random random = new Random(7);
            for (int stream = 0; stream < 5_000; stream++) {
                WeightlessDriftCheck plain = new WeightlessDriftCheck();
                WeightlessDriftCheck told = new WeightlessDriftCheck();
                plain.observe(at(0), false, 0);
                told.observe(at(0), false, 0);
                double x = 0;
                double v = random.nextDouble() * 0.3;
                boolean cheat = random.nextBoolean();
                for (int tick = 1; tick <= 150; tick++) {
                    if (cheat && tick > 60) {
                        v += 0.02;
                    }
                    if (random.nextInt(25) != 0) {
                        x += v;
                    }
                    WeightlessDriftCheck.Verdict a = plain.observe(at(x), true, tick);
                    WeightlessDriftCheck.Verdict b = told.observe(at(x), true, tick);
                    told.accelerate(WorldVector.ZERO, tick);
                    assertEquals(a, b, "stream " + stream + " tick " + tick);
                    if (a == WeightlessDriftCheck.Verdict.REWIND) {
                        assertEquals(plain.rewindTo(), told.rewindTo());
                        break;
                    }
                    assertEquals(plain.referenceVelocity(), told.referenceVelocity());
                }
            }
        }

        @Test
        @DisplayName("it is refused, and changes nothing, while the player touches something or the line is not yet "
                + "known")
        void onlyWhileTracking() {
            WeightlessDriftCheck check = new WeightlessDriftCheck();
            assertEquals(Optional.empty(), check.accelerate(push, 0));
            check.observe(at(0), false, 0);
            assertEquals(Optional.empty(), check.accelerate(push, 1), "in contact");
            for (int tick = 1; tick <= 60; tick++) {
                check.observe(at(0), true, tick);
            }
            assertEquals(Optional.empty(), check.accelerate(push, 60),
                    "still settling: a player at rest is given three windows before the line is taken");
            assertEquals(WorldVector.ZERO, check.referenceVelocity());
            assertFalse(check.tracking());
            check.observe(at(0), true, 61);
            assertTrue(check.tracking());
            assertTrue(check.accelerate(push, 61).isPresent(), "tracking from the settling window's end");
            check.observe(at(0), false, 62);
            assertEquals(Optional.empty(), check.accelerate(push, 62), "touching again");
        }

        @Test
        @DisplayName("an honest player pushed every tick for 12,000 ticks never strikes and is never rewound, and the "
                + "line holds 0.3 m/s^2 along the seed's direction")
        void honestPushedPlayerIsLeftAlone() {
            WorldPoint[] position = {at(0)};
            WorldVector[] velocity = {WorldVector.ZERO};
            WeightlessDriftCheck check = settled(position, velocity);
            assertEquals(WeightlessDriftCheck.Verdict.OK,
                    follow(check, position, velocity, WorldVector.ZERO, 66, 400, true));
            WorldVector line = check.referenceVelocity();
            double seconds = 400 / 20.0;
            assertEquals(IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED * seconds,
                    line.length() * 20.0, 1.0e-9, "after 20 s the line is 6 m/s");
            WorldVector direction = IonCurrent.direction(12_345L);
            assertEquals(direction.x(), line.x() / line.length(), 1.0e-9);
            assertEquals(direction.z(), line.z() / line.length(), 1.0e-9);
            assertEquals(WeightlessDriftCheck.Verdict.OK,
                    follow(check, position, velocity, WorldVector.ZERO, 466, 11_600, true));
            assertEquals(0, check.violations());
        }

        @Test
        @DisplayName("the push does not blind the check: the same player who also thrusts is struck and rewound")
        void cheatingInsideTheFieldIsStillCaught() {
            WorldPoint[] position = {at(0)};
            WorldVector[] velocity = {WorldVector.ZERO};
            WeightlessDriftCheck check = settled(position, velocity);
            assertEquals(WeightlessDriftCheck.Verdict.OK,
                    follow(check, position, velocity, WorldVector.ZERO, 66, 200, true));
            assertEquals(0, check.violations());
            WorldVector thrust = new WorldVector(0.2, 0.0, 0.0);
            WeightlessDriftCheck.Verdict verdict = follow(check, position, velocity, thrust, 266, 400, true);
            assertEquals(WeightlessDriftCheck.Verdict.REWIND, verdict, "thrust inside the field is still thrust");
            assertTrue(check.violations() >= 3, "three strikes: " + check.violations());
            // The rewind puts them where the accelerated line says they are: where an honest player, who followed
            // every velocity the server told them, now is.
            assertEquals(ghostWhenRewound.x(), rewoundTo.x(), 1.0e-6);
            assertEquals(ghostWhenRewound.y(), rewoundTo.y(), 1.0e-6);
            assertEquals(ghostWhenRewound.z(), rewoundTo.z(), 1.0e-6);
        }

        @Test
        @DisplayName("a velocity the server changed without telling the check is rewound after three strikes in "
                + "ten seconds: the flag is what makes the push legitimate")
        void anUntoldPushIsRewound() {
            WorldPoint[] position = {at(0)};
            WorldVector[] velocity = {WorldVector.ZERO};
            WeightlessDriftCheck check = settled(position, velocity);
            WeightlessDriftCheck.Verdict verdict = follow(check, position, velocity, WorldVector.ZERO, 66, 600, false);
            assertEquals(WeightlessDriftCheck.Verdict.REWIND, verdict);
            assertTrue(check.violations() >= 3);
        }

        @Test
        @DisplayName("a window is compared with the line's mean velocity, not its last: a push twenty times the ion "
                + "current's, followed exactly, is never struck")
        void meanNotEnd() {
            WorldVector strong = new WorldVector(0.015, 0.0, 0.0);
            WorldPoint[] position = {at(0)};
            WorldVector[] velocity = {WorldVector.ZERO};
            WeightlessDriftCheck check = settled(position, velocity);
            for (int tick = 66; tick < 666; tick++) {
                position[0] = place(position[0], velocity[0]);
                assertEquals(WeightlessDriftCheck.Verdict.OK, check.observe(position[0], true, tick), "tick " + tick);
                velocity[0] = check.accelerate(strong, tick).orElseThrow();
            }
            assertEquals(0, check.violations());
        }

        @Test
        @DisplayName("an impulse after pushing is the new line, from where the player is, and acceleration builds "
                + "on it")
        void impulseResetsTheLine() {
            WorldPoint[] position = {at(0)};
            WorldVector[] velocity = {WorldVector.ZERO};
            WeightlessDriftCheck check = settled(position, velocity);
            follow(check, position, velocity, WorldVector.ZERO, 66, 200, true);
            WorldVector knock = new WorldVector(0.0, 0.0, 0.7);
            check.impulse(position[0], knock, 266);
            assertEquals(knock, check.referenceVelocity());
            velocity[0] = knock;
            assertEquals(WeightlessDriftCheck.Verdict.OK, follow(check, position, velocity, WorldVector.ZERO, 267,
                    300, true));
            assertEquals(knock.z() + 300 * push.z(), check.referenceVelocity().z(), 1.0e-9);
            assertEquals(0, check.violations());
        }
    }
}
