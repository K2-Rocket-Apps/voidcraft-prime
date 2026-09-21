package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImpactDetailTest {

    @Test
    @DisplayName("near the viewer, full detail is selected")
    void nearIsFull() {
        assertEquals(ImpactDetail.FULL, ImpactDetail.select(0.0, 96.0, 192.0));
        assertEquals(ImpactDetail.FULL, ImpactDetail.select(95.9, 96.0, 192.0));
    }

    @Test
    @DisplayName("between the two thresholds, detail is reduced")
    void betweenThresholdsIsReduced() {
        assertEquals(ImpactDetail.REDUCED, ImpactDetail.select(96.0, 96.0, 192.0));
        assertEquals(ImpactDetail.REDUCED, ImpactDetail.select(191.9, 96.0, 192.0));
    }

    @Test
    @DisplayName("at or past the cull radius, the sequence is culled")
    void pastCullRadiusIsCulled() {
        assertEquals(ImpactDetail.CULLED, ImpactDetail.select(192.0, 96.0, 192.0));
        assertEquals(ImpactDetail.CULLED, ImpactDetail.select(500.0, 96.0, 192.0));
    }

    @Test
    @DisplayName("a non-finite or absurd distance culls rather than drawing at an unknown range")
    void nonFiniteOrAbsurdDistanceCulls() {
        assertEquals(ImpactDetail.CULLED, ImpactDetail.select(Double.NaN, 96.0, 192.0));
        assertEquals(ImpactDetail.CULLED, ImpactDetail.select(Double.POSITIVE_INFINITY, 96.0, 192.0));
        assertEquals(ImpactDetail.CULLED,
                ImpactDetail.select(ImpactDetail.MAX_DRAWABLE_RANGE_METRES + 1.0, 96.0, 192.0));
    }

    @Test
    @DisplayName("a negative distance is treated as zero")
    void negativeDistanceIsZero() {
        assertEquals(ImpactDetail.FULL, ImpactDetail.select(-50.0, 96.0, 192.0));
    }

    @Test
    @DisplayName("only FULL draws sparks; only CULLED draws nothing")
    void onlyFullDrawsSparks() {
        assertTrue(ImpactDetail.FULL.drawsSparks());
        assertFalse(ImpactDetail.REDUCED.drawsSparks());
        assertFalse(ImpactDetail.CULLED.drawsSparks());

        assertTrue(ImpactDetail.FULL.drawsAnything());
        assertTrue(ImpactDetail.REDUCED.drawsAnything());
        assertFalse(ImpactDetail.CULLED.drawsAnything());
    }

    @Test
    @DisplayName("invalid thresholds are refused")
    void invalidThresholdsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> ImpactDetail.select(0.0, 0.0, 192.0));
        assertThrows(IllegalArgumentException.class, () -> ImpactDetail.select(0.0, 200.0, 192.0));
        assertThrows(IllegalArgumentException.class, () -> ImpactDetail.select(0.0, -1.0, 192.0));
        assertThrows(IllegalArgumentException.class, () -> ImpactDetail.select(0.0, 96.0, Double.NaN));
    }
}
