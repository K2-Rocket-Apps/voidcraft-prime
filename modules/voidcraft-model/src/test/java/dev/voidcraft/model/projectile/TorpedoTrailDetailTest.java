package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The level-of-detail rule Issue #154's LOD acceptance criteria state, as arithmetic. */
class TorpedoTrailDetailTest {

    private static final double REDUCED_BEYOND = 96.0;
    private static final double CULL_BEYOND = 192.0;

    private static TorpedoTrailDetail at(double distanceMetres) {
        return TorpedoTrailDetail.select(distanceMetres, REDUCED_BEYOND, CULL_BEYOND);
    }

    @Test
    @DisplayName("inside the near threshold the trail emits at full detail")
    void nearRoundsEmitInFull() {
        assertEquals(TorpedoTrailDetail.FULL, at(0.0));
        assertEquals(TorpedoTrailDetail.FULL, at(REDUCED_BEYOND - 1.0));
    }

    @Test
    @DisplayName("at and past the near threshold emission is throttled")
    void distantRoundsEmitLessOften() {
        assertEquals(TorpedoTrailDetail.REDUCED, at(REDUCED_BEYOND));
        assertEquals(TorpedoTrailDetail.REDUCED, at(CULL_BEYOND - 0.5));
    }

    @Test
    @DisplayName("at and past the interest radius nothing is emitted")
    void roundsPastTheInterestRadiusAreCulled() {
        assertEquals(TorpedoTrailDetail.CULLED, at(CULL_BEYOND));
        assertEquals(TorpedoTrailDetail.CULLED, at(CULL_BEYOND * 2.0));
    }

    @Test
    @DisplayName("a negative range is treated as zero rather than culling a round at the camera")
    void negativeRangeEmitsInFull() {
        assertEquals(TorpedoTrailDetail.FULL, at(-1.0));
    }

    @Test
    @DisplayName("a range that cannot be drawn is culled rather than guessed at")
    void undrawableRangesAreCulled() {
        assertEquals(TorpedoTrailDetail.CULLED, at(Double.NaN));
        assertEquals(TorpedoTrailDetail.CULLED, at(Double.POSITIVE_INFINITY));
        assertEquals(TorpedoTrailDetail.CULLED,
                at(TorpedoTrailDetail.MAX_DRAWABLE_RANGE_METRES + 1.0),
                "a finite coordinate is not the same as a drawable one");
    }

    @Test
    @DisplayName("thresholds that do not bracket each other are a programming error, not a guess")
    void degenerateThresholdsThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> TorpedoTrailDetail.select(10.0, 0.0, CULL_BEYOND));
        assertThrows(IllegalArgumentException.class,
                () -> TorpedoTrailDetail.select(10.0, CULL_BEYOND, REDUCED_BEYOND));
        assertThrows(IllegalArgumentException.class,
                () -> TorpedoTrailDetail.select(10.0, REDUCED_BEYOND, Double.NaN));
    }

    @Test
    @DisplayName("only the culled level stops emission")
    void onlyCulledStopsEmission() {
        assertTrue(TorpedoTrailDetail.FULL.emitsPoints());
        assertTrue(TorpedoTrailDetail.REDUCED.emitsPoints());
        assertFalse(TorpedoTrailDetail.CULLED.emitsPoints());
    }
}
