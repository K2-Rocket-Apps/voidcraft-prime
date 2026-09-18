package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
        assertEquals(true, WeaponBeamDetail.FULL.drawsCore());
        assertEquals(true, WeaponBeamDetail.FULL.drawsGlowAndFlashes());
        assertEquals(true, WeaponBeamDetail.CORE_ONLY.drawsCore());
        assertEquals(false, WeaponBeamDetail.CORE_ONLY.drawsGlowAndFlashes());
        assertEquals(false, WeaponBeamDetail.CULLED.drawsCore());
        assertEquals(false, WeaponBeamDetail.CULLED.drawsGlowAndFlashes());
    }
}
