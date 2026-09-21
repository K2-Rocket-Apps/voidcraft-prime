package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HullImpactFeedbackTuningTest {

    @Test
    @DisplayName("the shipped defaults are internally consistent")
    void defaults() {
        HullImpactFeedbackTuning tuning = HullImpactFeedbackTuning.defaults();
        assertTrue(tuning.maxActiveTotal() >= tuning.maxActivePerShip());
        assertTrue(tuning.lifetimeTicks() > 0);
        assertTrue(tuning.fullIntensityMutationUnits() > 0);
    }

    @Test
    @DisplayName("a non-positive per-ship cap is refused")
    void perShipCapMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(0, 32, 20, 20, 12));
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(-1, 32, 20, 20, 12));
    }

    @Test
    @DisplayName("the total cap can never fall below the per-ship cap")
    void totalCapAtLeastPerShip() {
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(8, 7, 20, 20, 12));
        assertEquals(8, new HullImpactFeedbackTuning(8, 8, 20, 20, 12).maxActiveTotal());
    }

    @Test
    @DisplayName("lifetime must be positive and the glow tail must not be negative")
    void lifetimeAndTail() {
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(8, 32, 0, 20, 12));
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(8, 32, 20, -1, 12));
        assertEquals(0, new HullImpactFeedbackTuning(8, 32, 20, 0, 12).glowTailTicks());
    }

    @Test
    @DisplayName("full intensity mutation units must be positive")
    void fullIntensityMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(8, 32, 20, 20, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactFeedbackTuning(8, 32, 20, 20, -5));
    }
}
