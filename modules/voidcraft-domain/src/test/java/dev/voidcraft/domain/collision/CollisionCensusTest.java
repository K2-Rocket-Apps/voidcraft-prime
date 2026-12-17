package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

class CollisionCensusTest {
    @Test
    void theAxisAndSignedPlaneOfAVerticalRamMeasureTheVerticalPatch() {
        assertEquals("y", CollisionLaunch.axis(new WorldVector(0, -10, 0)));
        assertEquals("y", CollisionLaunch.axis(new WorldVector(.1, 10, .2)));
        assertEquals("x", CollisionLaunch.axis(new WorldVector(5, -1, 0)));
        assertEquals("z", CollisionLaunch.axis(new WorldVector(0, 0, -1)));
    }

    @Test
    void capitalExtentReportsOnlyTheBoundedPatchAndNeverAnInventedWholeCount() {
        var start = new BlockCell(0, 0, 0);
        var limit = BlockRegion.between(start, new BlockCell(99, 99, 99));
        var capital = BlockRegion.between(start, new BlockCell(100, 99, 99));
        var patch = BlockRegion.between(start, new BlockCell(8, 8, 8));
        assertTrue(CollisionBodyPort.fullCensus(limit));
        assertFalse(CollisionBodyPort.fullCensus(capital));
        var partial = CollisionBodyPort.Blocks.patch(patch, "abcd");
        assertEquals(-1, partial.count());
        assertTrue(partial.digest().isEmpty());
        assertEquals("abcd", partial.regionDigest());
        assertEquals(729, partial.regionCells());
        assertThrows(IllegalArgumentException.class, () -> CollisionBodyPort.Blocks.patch(limit, "abcd"));
    }
}
