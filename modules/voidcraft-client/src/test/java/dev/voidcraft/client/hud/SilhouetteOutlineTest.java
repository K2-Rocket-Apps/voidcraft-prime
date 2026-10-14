package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.BitSet;
import org.junit.jupiter.api.Test;

/** ADR-0130: a disclosed shell is drawn as its corners, not as a grid of cells. */
class SilhouetteOutlineTest {

    private static HullSilhouetteProjection solid(int x, int y, int z) {
        BitSet shell = new BitSet();
        shell.set(0, x * y * z);
        return new HullSilhouetteProjection(new ContactToken(3), x, y, z, shell);
    }

    @Test
    void oneCellIsACube() {
        assertEquals(12, SilhouetteOutline.of(solid(1, 1, 1)).edges());
    }

    @Test
    void aBlockOfCellsIsStillOneBoxWithNoSeams() {
        assertEquals(12, SilhouetteOutline.of(solid(4, 2, 8)).edges(),
                "the seams between cells of one flat face are not corners");
    }

    @Test
    void anLShapeHasItsInnerCornerToo() {
        // Two cells along z, one more on top of the first: an L in profile.
        BitSet shell = new BitSet();
        shell.set((0 * 2 + 0) * 2 + 0);
        shell.set((0 * 2 + 0) * 2 + 1);
        shell.set((0 * 2 + 1) * 2 + 0);
        SilhouetteOutline outline = SilhouetteOutline.of(new HullSilhouetteProjection(new ContactToken(3), 1, 2, 2,
                shell));
        // The L prism: two L faces of six corners each, joined by six edges across; the inner corner is one of them.
        assertEquals(18, outline.edges());
    }

    @Test
    void itIsCentredAndScaledToItsLongestSideWithTheBowForward() {
        SilhouetteOutline outline = SilhouetteOutline.of(solid(2, 1, 8));
        float minZ = Float.MAX_VALUE;
        float maxZ = -Float.MAX_VALUE;
        float maxX = 0;
        for (int edge = 0; edge < outline.edges(); edge++) {
            for (int end = 0; end < 2; end++) {
                minZ = Math.min(minZ, outline.at(edge, end, 2));
                maxZ = Math.max(maxZ, outline.at(edge, end, 2));
                maxX = Math.max(maxX, Math.abs(outline.at(edge, end, 0)));
            }
        }
        assertEquals(-1.0f, minZ, 1e-6f);
        assertEquals(1.0f, maxZ, 1e-6f);
        assertEquals(0.25f, maxX, 1e-6f, "two cells across an eight-cell length");
        assertTrue(outline.edges() > 0);
    }
}
