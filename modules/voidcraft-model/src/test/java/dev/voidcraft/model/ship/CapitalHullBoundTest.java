package dev.voidcraft.model.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CapitalHullBoundTest {

    @Test
    void theCutoffIsTwoMillionCells() {
        assertEquals(2_000_000L, CapitalHullBound.CELLS);
    }

    @Test
    void theBoundaryIsInclusiveAndExactOnEveryAxisOrder() {
        assertTrue(CapitalHullBound.reaches(2_000, 1_000, 1));
        assertTrue(CapitalHullBound.reaches(1, 2_000, 1_000));
        assertTrue(CapitalHullBound.reaches(1_000, 1, 2_000));
        assertFalse(CapitalHullBound.reaches(1_999, 1_000, 1));
        assertFalse(CapitalHullBound.reaches(1, 1, 1_999_999), "1,999,999 cells");
        assertTrue(CapitalHullBound.reaches(1, 1, 2_000_000), "2,000,000 cells");
        assertTrue(CapitalHullBound.reaches(126, 126, 126), "126^3 = 2,000,376");
        assertTrue(CapitalHullBound.reaches(125, 125, 128), "2,000,000 exactly is capital: 125 x 125 x 128");
        assertFalse(CapitalHullBound.reaches(125, 125, 127), "1,984,375 cells");
    }

    @Test
    void anEmptyOrInvertedExtentIsNeverCapital() {
        assertFalse(CapitalHullBound.reaches(0, 400, 400));
        assertFalse(CapitalHullBound.reaches(400, -1, 400));
        assertFalse(CapitalHullBound.reaches(400, 400, 0));
    }

    @Test
    void anExtentAsWideAsTheIntRangeDecidesWithoutOverflowing() {
        long wide = 1L << 32;
        assertTrue(CapitalHullBound.reaches(wide, wide, wide));
        assertTrue(CapitalHullBound.reaches(1, 1, wide), "one long side alone");
        assertFalse(CapitalHullBound.reaches(1, 1, CapitalHullBound.CELLS - 1));
    }
}
