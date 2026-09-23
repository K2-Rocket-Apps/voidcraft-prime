package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pins the invariants {@link TorpedoTrailStyle}'s own javadoc claims, the way {@code
 * WeaponTracerStyle}'s compact constructor pins its own — except this style is a table of bare
 * constants rather than a validated record, so the invariants are asserted here instead.
 */
class TorpedoTrailStyleTest {

    @Test
    @DisplayName("the reduced-detail threshold sits strictly inside the draw range")
    void reducedThresholdIsInsideDrawRange() {
        assertTrue(TorpedoTrailStyle.REDUCED_BEYOND_METRES > 0.0);
        assertTrue(TorpedoTrailStyle.REDUCED_BEYOND_METRES < TorpedoTrailStyle.MAX_DRAW_RANGE_METRES);
    }

    @Test
    @DisplayName("reduced detail emits less often and lives a shorter life than full detail")
    void reducedDetailIsStrictlySmaller() {
        assertTrue(TorpedoTrailStyle.REDUCED_EMISSION_INTERVAL_TICKS > TorpedoTrailStyle.EMISSION_INTERVAL_TICKS,
                "throttled emission must be less frequent, not more");
        assertTrue(TorpedoTrailStyle.REDUCED_POINT_LIFETIME_TICKS < TorpedoTrailStyle.POINT_LIFETIME_TICKS,
                "a reduced-detail point must live a shorter life, which is what shrinks the point budget");
    }

    @Test
    @DisplayName("every timing constant is positive")
    void timingConstantsArePositive() {
        assertTrue(TorpedoTrailStyle.EMISSION_INTERVAL_TICKS > 0);
        assertTrue(TorpedoTrailStyle.REDUCED_EMISSION_INTERVAL_TICKS > 0);
        assertTrue(TorpedoTrailStyle.POINT_LIFETIME_TICKS > 0);
        assertTrue(TorpedoTrailStyle.REDUCED_POINT_LIFETIME_TICKS > 0);
        assertTrue(TorpedoTrailStyle.MAX_ACTIVE_POINTS > 0);
        assertTrue(TorpedoTrailStyle.MAX_TRACKED_ROUNDS > 0);
    }

    @Test
    @DisplayName("the alpha cap is a genuine cap, strictly below the live round's own steady glow")
    void alphaScaleIsBelowFull() {
        assertTrue(TorpedoTrailStyle.MAX_ALPHA_SCALE > 0.0);
        assertTrue(TorpedoTrailStyle.MAX_ALPHA_SCALE < 1.0,
                "a trail point at its very freshest must still read dimmer than the round's own "
                        + "engine glow, which is drawn at full alpha every frame");
    }

    @Test
    @DisplayName("emissionIntervalTicks and pointLifetimeTicks answer per detail level, not a fixed pair")
    void detailLevelSelectsTheRightPair() {
        assertEquals(TorpedoTrailStyle.EMISSION_INTERVAL_TICKS,
                TorpedoTrailStyle.emissionIntervalTicks(TorpedoTrailDetail.FULL));
        assertEquals(TorpedoTrailStyle.REDUCED_EMISSION_INTERVAL_TICKS,
                TorpedoTrailStyle.emissionIntervalTicks(TorpedoTrailDetail.REDUCED));
        assertEquals(TorpedoTrailStyle.POINT_LIFETIME_TICKS,
                TorpedoTrailStyle.pointLifetimeTicks(TorpedoTrailDetail.FULL));
        assertEquals(TorpedoTrailStyle.REDUCED_POINT_LIFETIME_TICKS,
                TorpedoTrailStyle.pointLifetimeTicks(TorpedoTrailDetail.REDUCED));
    }

    @Test
    @DisplayName("the draw range matches the broadcast interest radius, so nothing is emitted past it")
    void drawRangeMatchesInterestRadius() {
        assertEquals(192.0, TorpedoTrailStyle.MAX_DRAW_RANGE_METRES);
    }
}
