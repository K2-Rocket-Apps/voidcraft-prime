package dev.voidcraft.model.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.Test;

class DeckSupportTest {

    private static final BlockCell CELL = new BlockCell(0, 10, 0);

    @Test
    void aPartialShapeSupportsOnlyTheFootprintAboveItsActualTop() {
        BlockCollisionBox bottomSlab = new BlockCollisionBox(0, 0, 0, 1, 0.5, 1);
        assertTrue(DeckSupport.supports(new ModelPoint(0.5, 10.5, 0.5), CELL, bottomSlab));
        assertFalse(DeckSupport.supports(new ModelPoint(0.5, 10.4, 0.5), CELL, bottomSlab),
                "a shape above the feet is not a deck under them");
        BlockCollisionBox thinPost = new BlockCollisionBox(0.4, 0, 0.4, 0.6, 1, 0.6);
        assertFalse(DeckSupport.supports(new ModelPoint(1.0, 11, 0.5), CELL, thinPost),
                "occupying the cell does not fill the gap next to the post");
        assertTrue(DeckSupport.supports(new ModelPoint(0.85, 11, 0.5), CELL, thinPost));
    }

    @Test
    void edgeTangencyDoesNotHoldButARealOverlapAcrossASeamDoes() {
        assertTrue(DeckSupport.supports(new ModelPoint(1.2, 11, 0.5), CELL, BlockCollisionBox.FULL_CELL));
        assertFalse(DeckSupport.supports(new ModelPoint(1.3, 11, 0.5), CELL, BlockCollisionBox.FULL_CELL));
        assertTrue(DeckSupport.supports(new ModelPoint(1, 11, 1), CELL, BlockCollisionBox.FULL_CELL));
        assertTrue(DeckSupport.supports(new ModelPoint(0.5, 11 - 1e-8, 0.5), CELL,
                BlockCollisionBox.FULL_CELL), "roundoff in a ship transform is tolerated");
    }

    @Test
    void supportSearchIsBoundedAndARealFallBelowOrFarAboveDeckIsNotSupport() {
        for (double x : new double[] {-17, -0.1, 0, 0.3, 0.9, 16}) {
            for (double z : new double[] {-17, -0.1, 0, 0.3, 0.9, 16}) {
                assertTrue(DeckSupport.searchRegion(new ModelPoint(x, 11.5, z)).cellCount() <= 16);
            }
        }
        assertTrue(DeckSupport.supports(new ModelPoint(0.5, 13.9, 0.5), CELL, BlockCollisionBox.FULL_CELL));
        assertFalse(DeckSupport.supports(new ModelPoint(0.5, 14.1, 0.5), CELL, BlockCollisionBox.FULL_CELL));
        assertFalse(DeckSupport.supports(new ModelPoint(0.5, 9, 0.5), CELL, BlockCollisionBox.FULL_CELL));
    }

    @Test
    void theReachIsCloseOutsideAsBeforeInsideAndARealDropOnceHeld() {
        assertEquals(DeckSupport.CATCH_REACH, DeckSupport.reach(false, true, false));
        assertEquals(DeckSupport.CATCH_REACH, DeckSupport.reach(false, false, false));
        assertEquals(DeckSupport.SEARCH_CELLS, DeckSupport.reach(false, true, true));
        assertEquals(DeckSupport.SEARCH_CELLS, DeckSupport.reach(true, true, false));
        assertEquals(DeckSupport.FALL_REACH, DeckSupport.reach(true, false, false));
        assertEquals(DeckSupport.FALL_REACH, DeckSupport.reach(true, false, true));
    }

    @Test
    void aCeilingIsAShapeOverTheHeadWithinThreeBlocks() {
        ModelPoint feet = new ModelPoint(0.5, 11, 0.5);
        assertTrue(DeckSupport.ceiling(feet, new BlockCell(0, 13, 0), BlockCollisionBox.FULL_CELL));
        assertTrue(DeckSupport.ceiling(feet, new BlockCell(0, 15, 0), BlockCollisionBox.FULL_CELL));
        assertFalse(DeckSupport.ceiling(feet, new BlockCell(0, 16, 0), BlockCollisionBox.FULL_CELL),
                "more than three blocks over the head is open sky");
        assertFalse(DeckSupport.ceiling(feet, new BlockCell(0, 12, 0), new BlockCollisionBox(0, 0, 0, 1, 0.5, 1)),
                "a shape below the top of the head is not over it");
        assertFalse(DeckSupport.ceiling(feet, new BlockCell(1, 13, 0), BlockCollisionBox.FULL_CELL),
                "beside the head is not over it");
        assertTrue(DeckSupport.ceilingRegion(feet).cellCount() <= 16);
        assertEquals(12.5, DeckSupport.top(new BlockCell(0, 12, 0), new BlockCollisionBox(0, 0, 0, 1, 0.5, 1)));
    }
}
