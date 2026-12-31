package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Issue #999's level choice: the coarsest level that still looks no blockier than about a pixel and a half.
 *
 * <p>Red without {@link FarHullLevels}: every hull would be drawn at her finest level at any distance (a Cosco's
 * thirty thousand quads for a dot), or at her coarsest close up (twenty-metre blocks); red without the hysteresis a
 * hull at the boundary would flicker between two levels as the player breathes.
 */
class FarHullLevelsTest {
    /** 1080 pixels high at 70 degrees: about 771 pixels a radian. */
    private static final double PX = FarHullLevels.pixelsPerRadian(Math.toRadians(70), 1080);
    private static final double[] CELLS = {4, 8, 16};

    @Test
    void fartherIsCoarser() {
        // L2's 16 m cells are 1.6 px at 7.7 km; L1's 8 m at 3.9 km.
        assertEquals(2, FarHullLevels.choose(CELLS, 9_000, PX, -1));
        assertEquals(1, FarHullLevels.choose(CELLS, 5_000, PX, -1));
        assertEquals(0, FarHullLevels.choose(CELLS, 2_000, PX, -1));
        assertEquals(0, FarHullLevels.choose(CELLS, 300, PX, -1), "nothing finer than the finest");
    }

    @Test
    void aLevelIsKeptAcrossTheBoundaryUntilClearlyPastIt() {
        double boundary = 16 * PX / FarHullLevels.CELL_PIXELS; // where L2's cell is exactly the limit
        assertEquals(1, FarHullLevels.choose(CELLS, boundary * 1.1, PX, 1), "L1 is kept just past the boundary");
        assertEquals(2, FarHullLevels.choose(CELLS, boundary * 1.3, PX, 1), "and left once clearly past it");
        assertEquals(2, FarHullLevels.choose(CELLS, boundary * 0.9, PX, 2), "L2 is kept just inside");
        assertEquals(1, FarHullLevels.choose(CELLS, boundary * 0.75, PX, 2), "and left once clearly inside");
    }

    @Test
    void onlyHeldLevelsAreChosen() {
        double[] coarseOnly = {Double.NaN, Double.NaN, 16};
        assertEquals(2, FarHullLevels.choose(coarseOnly, 500, PX, -1), "the coarse level until the fine one arrives");
        assertEquals(-1, FarHullLevels.choose(new double[] {Double.NaN, Double.NaN, Double.NaN}, 500, PX, -1));
    }

    @Test
    void theExpectedCellsFollowTheServersGrid() {
        double[] cosco = FarHullLevels.expected(300); // about 600 m long
        assertEquals(5, cosco[0]);
        assertEquals(20, cosco[2]);
        assertEquals(1, FarHullLevels.expected(20)[0], "a small hull is one block a cell");
    }
}
