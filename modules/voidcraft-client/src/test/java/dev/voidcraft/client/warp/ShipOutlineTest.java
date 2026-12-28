package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ShipOutlineTest {

    private static final double GAP = 0.45 + 32 * 0.004;

    @Test
    void aSolidBoxIsItsOwnShapeAllAlong() {
        ShipOutline outline = new ShipOutline(6, 4, 32);
        for (int z = 0; z < 32; z++) {
            for (int x = 0; x < 6; x++) {
                for (int y = 0; y < 4; y++) {
                    outline.block(x, y, z);
                }
            }
        }
        float[] s = outline.slices();
        for (int i = 0; i < ShipOutline.SLICES; i++) {
            assertEquals(0, s[i * 4], 1e-6);
            assertEquals(0, s[i * 4 + 1], 1e-6);
            assertEquals(3 + GAP, s[i * 4 + 2], 1e-5);
            assertEquals(2 + GAP, s[i * 4 + 3], 1e-5);
        }
    }

    @Test
    void theFirstSliceIsHerBow() {
        ShipOutline outline = new ShipOutline(10, 4, 32);
        for (int z = 0; z < 32; z++) {
            // One block wide at her bow (the greatest z), her whole breadth at her stern.
            int half = z > 15 ? 0 : 5;
            for (int x = 5 - half; x < Math.max(6, 5 + half); x++) {
                outline.block(x, 0, z);
            }
        }
        float[] s = outline.slices();
        assertTrue(s[2] < s[15 * 4 + 2], s[2] + " at the bow, " + s[15 * 4 + 2] + " at the stern");
        assertEquals(5 + GAP, s[15 * 4 + 2], 1e-5);
    }

    @Test
    void aGapInHerTakesTheSliceAheadOfItAndNothingGivesHerWholeBox() {
        ShipOutline split = new ShipOutline(4, 4, 32);
        split.block(1, 1, 31);
        split.block(1, 1, 0);
        for (float v : split.slices()) {
            assertTrue(Float.isFinite(v));
        }
        float[] none = new ShipOutline(4, 2, 32).slices();
        assertEquals(2 + GAP, none[2], 1e-5);
        assertEquals(1 + GAP, none[3], 1e-5);
        assertThrows(IllegalArgumentException.class, () -> new ShipOutline(0, 1, 1));
    }
}
