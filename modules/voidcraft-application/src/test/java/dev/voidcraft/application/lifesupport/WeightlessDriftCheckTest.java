package dev.voidcraft.application.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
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
}
