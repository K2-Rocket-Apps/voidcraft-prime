package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImpactPhaseWindowTest {

    @Test
    @DisplayName("a window is active on [startTicks, endTicks) and nowhere else")
    void activeOnItsHalfOpenRange() {
        ImpactPhaseWindow window = new ImpactPhaseWindow(2.0, 8.0);

        assertFalse(window.isActive(1.999));
        assertTrue(window.isActive(2.0));
        assertTrue(window.isActive(7.999));
        assertFalse(window.isActive(8.0));
    }

    @Test
    @DisplayName("progress is 0 at the start, 1 at the end, and linear between, clamped outside")
    void progressIsLinearAndClamped() {
        ImpactPhaseWindow window = new ImpactPhaseWindow(0.0, 4.0);

        assertEquals(0.0, window.progress(-10.0), 1e-9);
        assertEquals(0.0, window.progress(0.0), 1e-9);
        assertEquals(0.5, window.progress(2.0), 1e-9);
        assertEquals(1.0, window.progress(4.0), 1e-9);
        assertEquals(1.0, window.progress(100.0), 1e-9);
    }

    @Test
    @DisplayName("a zero-duration window is empty: never active, and its progress is always zero")
    void aZeroDurationWindowIsEmpty() {
        ImpactPhaseWindow skipped = new ImpactPhaseWindow(5.0, 5.0);

        assertTrue(skipped.isEmpty());
        assertFalse(skipped.isActive(5.0));
        assertFalse(skipped.isActive(0.0));
        assertEquals(0.0, skipped.progress(5.0), 1e-9);
    }

    @Test
    @DisplayName("a non-empty window is not empty")
    void aNonEmptyWindowIsNotEmpty() {
        assertFalse(new ImpactPhaseWindow(0.0, 1.0).isEmpty());
    }

    @Test
    @DisplayName("a negative start, or an end before the start, is refused")
    void invalidBoundsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ImpactPhaseWindow(-1.0, 2.0));
        assertThrows(IllegalArgumentException.class, () -> new ImpactPhaseWindow(5.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new ImpactPhaseWindow(Double.NaN, 2.0));
        assertThrows(IllegalArgumentException.class,
                () -> new ImpactPhaseWindow(0.0, Double.POSITIVE_INFINITY));
    }
}
