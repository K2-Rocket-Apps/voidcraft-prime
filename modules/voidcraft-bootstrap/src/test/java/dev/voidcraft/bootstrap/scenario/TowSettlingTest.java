package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The tow's "come to rest" wait in {@code voidcraft:space}: the Corvette has one main engine astern, so once she has
 * broken free nothing aboard her can take off the drift she is left with, and in space nothing else ever will. A
 * windowless run in the Cradle field failed there with her coasting at 0.60 m/s for a whole minute after All Stop.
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
    @DisplayName("a hull holding 0.60 m/s for five seconds coasts: the wait is over and says so")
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
    @DisplayName("a hull still braking is waited for: her speed falling restarts the five seconds")
    void brakingIsWaitedFor() {
        TowScenario.Settling settling = new TowScenario.Settling();
        double speed = 1.9;
        for (long tick = 0; tick < 3 * TowScenario.Settling.COAST_TICKS; tick++, speed -= 0.004) {
            assertFalse(settling.done(speed, tick), "still braking at " + speed);
        }
    }

    @Test
    @DisplayName("a hull still running fast is never taken for coasting")
    void fastIsNotCoasting() {
        TowScenario.Settling settling = new TowScenario.Settling();
        for (long tick = 0; tick < 3 * TowScenario.Settling.COAST_TICKS; tick++) {
            assertFalse(settling.done(5.0, tick));
        }
    }
}
