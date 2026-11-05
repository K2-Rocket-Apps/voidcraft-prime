package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Lock quality, bands and effective range of {@link LockQualityMath} (plan section 10.5, ADR-0156 D6). */
class LockQualityMathTest {

    @Test
    @DisplayName("the range factor is 1 at the pad, 0.5 at the nominal range and 0 beyond it")
    void rangeFactor() {
        assertEquals(1.0, LockQualityMath.rangeFactor(0, 256), 1.0e-12);
        assertEquals(0.5, LockQualityMath.rangeFactor(256, 256), 1.0e-12);
        assertEquals(0.0, LockQualityMath.rangeFactor(256.01, 256), 1.0e-12);
        assertEquals(1.0 - 0.5 * 0.25, LockQualityMath.rangeFactor(128, 256), 1.0e-12);
    }

    @Test
    @DisplayName("the report's worked example of five factors gives about 0.756, which is stable")
    void reportExample() {
        double q = LockQualityMath.quality(0.95, 0.90, 0.98, 0.95, 0.95);
        assertEquals(0.756, q, 0.001);
        assertEquals(LockQualityMath.Band.STABLE, LockQualityMath.band(q));
    }

    @Test
    @DisplayName("bands: stable at 0.75, unstable down to 0.60, refused below")
    void bands() {
        assertEquals(LockQualityMath.Band.STABLE, LockQualityMath.band(0.75));
        assertEquals(LockQualityMath.Band.UNSTABLE, LockQualityMath.band(0.7499));
        assertEquals(LockQualityMath.Band.UNSTABLE, LockQualityMath.band(0.60));
        assertEquals(LockQualityMath.Band.REFUSED, LockQualityMath.band(0.5999));
    }

    @Test
    @DisplayName("the quality is clamped to 1 even with the buffer's bonus")
    void clamped() {
        assertEquals(1.0, LockQualityMath.quality(1.0, LockQualityMath.BUFFER_FACTOR), 1.0e-12);
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.quality(-0.1));
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.quality(Double.NaN));
    }

    @Test
    @DisplayName("effective stable ranges are about 0.71 of nominal, 0.76 with a buffer: 180 / 725 / 2,900 m")
    void effectiveRange() {
        assertEquals(181.0, LockQualityMath.effectiveRange(256, false), 0.5);
        assertEquals(724.1, LockQualityMath.effectiveRange(1_024, false), 0.5);
        assertEquals(2_896.3, LockQualityMath.effectiveRange(4_096, false), 0.5);
        double withBuffer = LockQualityMath.effectiveRange(256, true);
        assertEquals(0.756, withBuffer / 256, 0.001);
        assertEquals(LockQualityMath.STABLE,
                LockQualityMath.quality(LockQualityMath.rangeFactor(withBuffer, 256), LockQualityMath.BUFFER_FACTOR),
                1.0e-9);
    }

    @Test
    @DisplayName("motion and interference factors follow the plan")
    void motionAndInterference() {
        assertEquals(1.0, LockQualityMath.motionFactor(0, 0), 1.0e-12);
        assertEquals(0.75, LockQualityMath.motionFactor(0.5, 0), 1.0e-12);
        assertEquals(0.5, LockQualityMath.motionFactor(5, 100), 1.0e-12);
        assertEquals(0.85, LockQualityMath.interferenceFactor(1), 1.0e-12);
        assertEquals(0.0, LockQualityMath.interferenceFactor(3), 1.0e-12);
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.interferenceFactor(4));
    }

    @Test
    @DisplayName("the seven-factor overload equals the list form, and non-finite inputs are refused")
    void sevenFactorsAndValidation() {
        assertEquals(LockQualityMath.quality(0.95, 0.9, 1, 0.9, 0.85, 1, 1.05),
                LockQualityMath.quality(new double[] {0.95, 0.9, 1, 0.9, 0.85, 1, 1.05}), 1.0e-12);
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.rangeFactor(10, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.rangeFactor(Double.NaN, 256));
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.effectiveRange(Double.NaN, false));
        assertThrows(IllegalArgumentException.class, () -> LockQualityMath.effectiveRange(-1, true));
        assertEquals(LockQualityMath.Band.REFUSED, LockQualityMath.band(Double.NaN));
    }
}
