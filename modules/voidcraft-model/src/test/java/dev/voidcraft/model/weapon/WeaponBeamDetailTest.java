package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponBeamDetailTest {

    private static final double CORE_ONLY_BEYOND = 48.0;
    private static final double CULL_BEYOND = 192.0;

    @Test
    @DisplayName("a tracer inside the core-only threshold draws every layer")
    void nearTracerDrawsEveryLayer() {
        assertEquals(
                WeaponBeamDetail.FULL,
                WeaponBeamDetail.select(0.0, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.FULL,
                WeaponBeamDetail.select(47.9, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("at and past the core-only threshold the effect degrades to the core alone")
    void pastThresholdDegradesToCore() {
        assertEquals(
                WeaponBeamDetail.CORE_ONLY,
                WeaponBeamDetail.select(48.0, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.CORE_ONLY,
                WeaponBeamDetail.select(191.9, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("at and past the cull radius nothing is drawn at all")
    void pastCullRadiusDrawsNothing() {
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.select(192.0, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.select(10_000.0, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a negative distance is treated as zero rather than wrapping to CULLED")
    void negativeDistanceIsTreatedAsZero() {
        assertEquals(
                WeaponBeamDetail.FULL,
                WeaponBeamDetail.select(-5.0, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a non-finite distance culls rather than drawing geometry at an unknown range")
    void nonFiniteDistanceCulls() {
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.select(Double.NaN, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.select(
                        Double.POSITIVE_INFINITY, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("thresholds that do not increase are refused rather than silently reordered")
    void unorderedThresholdsAreRefused() {
        assertThrows(
                IllegalArgumentException.class,
                () -> WeaponBeamDetail.select(10.0, 200.0, 192.0));
        assertThrows(
                IllegalArgumentException.class,
                () -> WeaponBeamDetail.select(10.0, 0.0, 192.0));
        assertThrows(
                IllegalArgumentException.class,
                () -> WeaponBeamDetail.select(10.0, 48.0, Double.NaN));
    }

    @Test
    @DisplayName("FULL is the only level that draws the outer glow and the flashes")
    void onlyFullDrawsEveryLayer() {
        assertTrue(WeaponBeamDetail.FULL.drawsCore());
        assertTrue(WeaponBeamDetail.FULL.drawsGlowAndFlashes());
        assertTrue(WeaponBeamDetail.CORE_ONLY.drawsCore());
        assertFalse(WeaponBeamDetail.CORE_ONLY.drawsGlowAndFlashes());
        assertFalse(WeaponBeamDetail.CULLED.drawsCore());
        assertFalse(WeaponBeamDetail.CULLED.drawsGlowAndFlashes());
    }

    @Test
    @DisplayName("a span selects on its nearer end, so a long shot landing at your feet reads full")
    void spanSelectsOnTheNearerEnd() {
        assertEquals(
                WeaponBeamDetail.FULL,
                WeaponBeamDetail.selectForSpan(2.0, 150.0, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.FULL,
                WeaponBeamDetail.selectForSpan(150.0, 2.0, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a span whose far end is beyond the drawable range is culled, near end or not")
    void spanWithAnUndrawableFarEndIsCulled() {
        // The bug this closes: selecting on the nearer end alone means the far end is never
        // range-checked, and a finite-but-absurd coordinate becomes Infinity at the float cast.
        double absurd = WeaponBeamDetail.MAX_DRAWABLE_RANGE_METRES + 1.0;

        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.selectForSpan(2.0, absurd, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.selectForSpan(2.0, 1.0e39, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.selectForSpan(absurd, 2.0, CORE_ONLY_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a span with a non-finite end at either end is culled")
    void spanWithANonFiniteEndIsCulled() {
        for (double bad : new double[] {
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertEquals(
                    WeaponBeamDetail.CULLED,
                    WeaponBeamDetail.selectForSpan(2.0, bad, CORE_ONLY_BEYOND, CULL_BEYOND));
            assertEquals(
                    WeaponBeamDetail.CULLED,
                    WeaponBeamDetail.selectForSpan(bad, 2.0, CORE_ONLY_BEYOND, CULL_BEYOND));
        }
    }

    @Test
    @DisplayName("the drawable bound clears the interest radius plus the longest shot a mount makes")
    void theDrawableBoundClearsEveryLegitimateShot() {
        double longestShotMetres = Math.max(
                WeaponTuning.beamDefaults().maxRangeCells(),
                WeaponTuning.spinalDefaults().maxRangeCells());

        assertTrue(
                WeaponBeamDetail.MAX_DRAWABLE_RANGE_METRES
                        > WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES + longestShotMetres,
                "the bound must never refuse a shot this game's weapons can actually make");
    }

    @Test
    @DisplayName("a span still degrades and culls on range once both ends are drawable")
    void spanStillAppliesTheRangeThresholds() {
        assertEquals(
                WeaponBeamDetail.CORE_ONLY,
                WeaponBeamDetail.selectForSpan(60.0, 70.0, CORE_ONLY_BEYOND, CULL_BEYOND));
        assertEquals(
                WeaponBeamDetail.CULLED,
                WeaponBeamDetail.selectForSpan(500.0, 600.0, CORE_ONLY_BEYOND, CULL_BEYOND));
    }
}
