package dev.voidcraft.model.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link TractorResistanceMath}: a polarized hull takes some of a beam's force off, never all, and pays for it. */
class TractorResistanceMathTest {

    @Test
    @DisplayName("a fully charged hull at power 3 resists its class maximum, light < standard < capital")
    void classOrdering() {
        double light = TractorResistanceMath.resistance(HullFieldTuning.LIGHT, 1.0, 3);
        double standard = TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 1.0, 3);
        double capital = TractorResistanceMath.resistance(HullFieldTuning.CAPITAL, 1.0, 3);
        assertTrue(light > 0.0 && light < standard && standard < capital, light + " " + standard + " " + capital);
        assertEquals(HullFieldTuning.STANDARD.tractorResistanceMaxPermille() / 1000.0
                * PolarizationMath.powerLevelFactor(3), standard, 1e-9);
    }

    @Test
    @DisplayName("resistance follows the struck section's charge, and an empty section resists nothing")
    void followsCharge() {
        double full = TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 1.0, 3);
        assertEquals(full / 2, TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 0.5, 3), 1e-9);
        assertEquals(0.0, TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 0.0, 3));
        assertEquals(0.0, TractorResistanceMath.resistance(HullFieldTuning.STANDARD, Double.NaN, 3));
        assertEquals(full, TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 7.0, 3), 1e-9,
                "a fraction above one is clamped");
    }

    @Test
    @DisplayName("no class at any power level ever takes off the whole beam")
    void neverImmune() {
        for (HullFieldTuning tuning : new HullFieldTuning[] {HullFieldTuning.LIGHT, HullFieldTuning.STANDARD,
                HullFieldTuning.CAPITAL}) {
            for (int level = 1; level <= 4; level++) {
                double share = TractorResistanceMath.resistance(tuning, 1.0, level);
                assertTrue(share < 1.0 && share <= TractorResistanceMath.HARD_CAP, tuning + " at " + level);
            }
        }
        assertTrue(TractorResistanceMath.resistance(HullFieldTuning.CAPITAL, 1.0, 4) < 1.0);
    }

    @Test
    @DisplayName("a higher power level resists more")
    void powerLevel() {
        assertTrue(TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 1.0, 1)
                < TractorResistanceMath.resistance(HullFieldTuning.STANDARD, 1.0, 4));
    }

    @Test
    @DisplayName("resisting drains the section and heats its emitters in proportion to the force taken off")
    void cost() {
        assertEquals(TractorResistanceMath.ENERGY_PER_MEGANEWTON_TICK, TractorResistanceMath.drain(1.0e6), 1e-9);
        assertEquals(2 * TractorResistanceMath.drain(1.0e6), TractorResistanceMath.drain(2.0e6), 1e-9);
        assertEquals(0.0, TractorResistanceMath.drain(0.0));
        assertEquals(0.0, TractorResistanceMath.drain(-5.0));
        assertEquals(0.0, TractorResistanceMath.drain(Double.POSITIVE_INFINITY));
        assertEquals(1, TractorResistanceMath.heat(1.0));
        assertEquals(3, TractorResistanceMath.heat(2.5e6));
        assertEquals(0, TractorResistanceMath.heat(0.0));
    }
}
