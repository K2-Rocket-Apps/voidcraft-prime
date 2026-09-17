package dev.voidcraft.model.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LockTuningTest {

    private static LockTuning with(int acquire, int hold, int brk) {
        return new LockTuning(acquire, hold, brk, 30, 50, 40, 100, 600, 600, 500, 4);
    }

    @Test
    @DisplayName("the shipped tuning is ordered so a lock is harder to get than to keep")
    void defaultIsHysteretic() {
        LockTuning tuning = LockTuning.DEFAULT;
        assertTrue(tuning.acquireThresholdPermille() >= tuning.holdThresholdPermille());
        assertTrue(tuning.holdThresholdPermille() >= tuning.breakThresholdPermille());
    }

    @Test
    @DisplayName("a lock that is harder to keep than to get is refused")
    void inverted() {
        assertThrows(IllegalArgumentException.class, () -> with(300, 400, 100));
        assertThrows(IllegalArgumentException.class, () -> with(500, 200, 300));
    }

    @Test
    @DisplayName("every threshold is permille and every clock is positive")
    void bounds() {
        assertThrows(IllegalArgumentException.class, () -> with(1001, 300, 100));
        assertThrows(IllegalArgumentException.class, () -> with(500, -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new LockTuning(420, 300, 120, 0, 50, 40, 100, 600, 600, 500, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new LockTuning(420, 300, 120, 30, -1, 40, 100, 600, 600, 500, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new LockTuning(420, 300, 120, 30, 50, 0, 100, 600, 600, 500, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new LockTuning(420, 300, 120, 30, 50, 40, 0, 600, 600, 500, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new LockTuning(420, 300, 120, 30, 50, 40, 100, 1001, 600, 500, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 0));
    }

    @Test
    @DisplayName("the acquisition step is the smallest that converts inside the tuned budget")
    void stepRoundsUp() {
        assertEquals(34, new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 4).acquireStepPermille());
        assertEquals(1000, new LockTuning(420, 300, 120, 1, 50, 40, 100, 600, 600, 500, 4).acquireStepPermille());
        for (int ticks = 1; ticks <= 200; ticks++) {
            LockTuning tuning = new LockTuning(420, 300, 120, ticks, 50, 40, 100, 600, 600, 500, 4);
            int step = tuning.acquireStepPermille();
            assertTrue(step * ticks >= 1000,
                    "a lock must convert within " + ticks + " qualifying ticks");
            assertTrue((step - 1) * ticks < 1000,
                    "a smaller step would still have converted in " + ticks + " ticks");
        }
    }
}
