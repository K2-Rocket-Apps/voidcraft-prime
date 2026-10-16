package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0134 Amendment 1: the projector's boot-in and scan sweep, as arithmetic of the client's clock. */
class TargetHoloMotionTest {

    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();

    @Test
    @DisplayName("a new target boots in: brackets first, then the model, over 0.6 s; the same target does not reboot")
    void bootIn() {
        TargetHoloMotion motion = new TargetHoloMotion();
        TargetHoloMotion.Phase start = motion.boot("contact 7 SHAPE", 10_000L);
        assertEquals(0.0, start.brackets());
        assertEquals(0.0, start.model());
        TargetHoloMotion.Phase early = motion.boot("contact 7 SHAPE", 10_150L);
        assertTrue(early.brackets() > 0.5 && early.model() == 0.0, "the brackets draw before the model");
        TargetHoloMotion.Phase late = motion.boot("contact 7 SHAPE", 10_400L);
        assertTrue(late.brackets() == 1.0 && late.model() > 0.0 && late.model() < 1.0);
        assertTrue(motion.boot("contact 7 SHAPE", 10_600L).done());
        assertTrue(motion.boot("contact 7 SHAPE", 99_000L).done(), "nothing changed: no reboot");
        assertFalse(motion.boot("contact 9 SHAPE", 99_001L).done(), "another target boots in again");
        assertFalse(motion.boot("contact 9 CLASS", 99_700L).done(), "a shape resolving boots in again");
    }

    @Test
    @DisplayName("nothing drawn from the start is not a boot-in")
    void nothingDrawn() {
        assertTrue(new TargetHoloMotion().boot(null, 5L).done());
    }

    @Test
    @DisplayName("the sweep passes and rests, and reduced motion or flashing turns it off")
    void sweep() {
        double passing = TargetHoloMotion.sweep(TargetHoloMotion.SWEEP_MS / 2, FULL);
        assertEquals(0.5, passing, 1e-9);
        assertTrue(Double.isNaN(TargetHoloMotion.sweep(TargetHoloMotion.SWEEP_MS + 10, FULL)), "rests between");
        assertTrue(Double.isNaN(TargetHoloMotion.sweep(TargetHoloMotion.SWEEP_MS / 2,
                new AccessibilityConfig(true, false, false, 1.0, false, true))));
        assertTrue(Double.isNaN(TargetHoloMotion.sweep(TargetHoloMotion.SWEEP_MS / 2,
                new AccessibilityConfig(false, true, false, 1.0, false, true))));
        for (long t = -9_000L; t < 9_000L; t += 37L) {
            double at = TargetHoloMotion.sweep(t, FULL);
            assertTrue(Double.isNaN(at) || (at >= 0.0 && at < 1.0), "within the model at " + t);
        }
    }
}
