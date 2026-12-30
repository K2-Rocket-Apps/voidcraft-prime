package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WarpCorridorTest {

    @Test
    void everySlotAndItsSurroundsAreInTheSector() {
        double last = (WarpCorridor.SLOTS_PER_ROW - 1) * WarpCorridor.SLOT_SPACING;
        assertTrue(WarpCorridor.inSector(WarpCorridor.X, WarpCorridor.Z), "the first slot");
        assertTrue(WarpCorridor.inSector(WarpCorridor.X + last, WarpCorridor.Z + last), "the last slot");
        assertTrue(WarpCorridor.inSector(WarpCorridor.X - 9_000, WarpCorridor.Z + 9_000), "pushed off a slot");
        assertTrue(WarpCorridor.inSector(WarpCorridor.X + last + 9_999, WarpCorridor.Z), "past the last slot");
    }

    @Test
    void ordinarySpaceIsNot() {
        assertFalse(WarpCorridor.inSector(0, 0), "the origin");
        assertFalse(WarpCorridor.inSector(40_000, 40_000), "the match arena");
        assertFalse(WarpCorridor.inSector(WarpCorridor.X - 10_001, WarpCorridor.Z), "short of the first column");
        double last = (WarpCorridor.SLOTS_PER_ROW - 1) * WarpCorridor.SLOT_SPACING;
        assertFalse(WarpCorridor.inSector(WarpCorridor.X, WarpCorridor.Z + last + 10_001), "beyond the last row");
        assertFalse(WarpCorridor.inSector(29_999_000, 29_999_000), "the world's edge");
    }
}
