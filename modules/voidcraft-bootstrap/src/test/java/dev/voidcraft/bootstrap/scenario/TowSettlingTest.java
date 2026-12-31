package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The tow's "come to rest" wait in {@code voidcraft:space}: the Corvette has one main engine astern, so once she has
 * broken free nothing aboard her can take off the drift she is left with, and in space nothing else ever will. A
 * windowless run in the Cradle field failed there with her tumbling at 0.57 to 0.85 m/s for a whole minute after
 * All Stop.
 */
class TowSettlingTest {

    @Test
    @DisplayName("a hull under 0.3 m/s is at rest at once")
    void restIsDone() {
        TowScenario.Settling settling = new TowScenario.Settling();
        assertTrue(settling.done(0.2, 10));
        assertFalse(settling.coasting());
    }

    @Test
    @DisplayName("a hull holding 0.60 m/s for five seconds drifts on: the wait is over and says so")
    void aSteadyCoastIsDone() {
        TowScenario.Settling settling = new TowScenario.Settling();
        long tick = 100;
        for (; tick < 100 + TowScenario.Settling.COAST_TICKS; tick++) {
            assertFalse(settling.done(0.60, tick), "not yet at tick " + tick);
        }
        assertTrue(settling.done(0.61, tick));
        assertTrue(settling.coasting());
        assertEquals(0.61, settling.speed(), 1e-9);
    }

    @Test
    @DisplayName("a hull torn free at 15 m/s in space, her All Stop applied and nothing aboard her that brakes,"
            + " drifts on: the wait is over however fast she goes")
    void aFastCoastIsDone() {
        TowScenario.Settling settling = new TowScenario.Settling();
        long tick = 0;
        boolean done = false;
        for (; tick <= 2 * TowScenario.Settling.COAST_TICKS && !done; tick++) {
            done = settling.done(15.15, tick, true);
        }
        assertTrue(done, "a coasting hull was never let go");
        assertTrue(settling.coasting());
    }

    @Test
    @DisplayName("a hull tumbling at 0.57 to 0.85 m/s, her one engine pushing her this way and that, is done")
    void aTumbleIsDone() {
        // What the Cradle field run read every 5 s: pitch -88 deg, spinning at 0.61 rad/s, 0.57 to 0.85 m/s.
        TowScenario.Settling settling = new TowScenario.Settling();
        boolean done = false;
        for (long tick = 0; tick < 4 * TowScenario.Settling.COAST_TICKS && !done; tick++) {
            done = settling.done(0.71 + 0.14 * Math.sin(2 * Math.PI * tick / 200.0), tick);
        }
        assertTrue(done, "a hull that no longer slows was never let go");
        assertTrue(settling.coasting());
    }

    @Test
    @DisplayName("a hull still braking is waited for: slowing by more than 0.1 m/s in five seconds")
    void brakingIsWaitedFor() {
        TowScenario.Settling settling = new TowScenario.Settling();
        double speed = 1.9;
        for (long tick = 0; tick < 3 * TowScenario.Settling.COAST_TICKS; tick++, speed -= 0.004) {
            assertFalse(settling.done(speed, tick), "still braking at " + speed);
        }
    }

    @Test
    @DisplayName("a hull still running fast, her All Stop not yet applied, is never taken for coasting")
    void fastIsNotCoasting() {
        TowScenario.Settling settling = new TowScenario.Settling();
        for (long tick = 0; tick < 3 * TowScenario.Settling.COAST_TICKS; tick++) {
            assertFalse(settling.done(5.0, tick));
        }
    }
}
