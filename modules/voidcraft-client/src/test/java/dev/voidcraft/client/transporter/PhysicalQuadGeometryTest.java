package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 6.4 step 2: a merged quad's corners and the local texture positions the shader tiles by. */
class PhysicalQuadGeometryTest {

    private static GreedyFaces.Merged merged(AppearanceGrid.Face face, int width, int height) {
        return new GreedyFaces.Merged(face, 7, 2, 3, 4, width, height, new int[4]);
    }

    @Test
    @DisplayName("an UP face of 40 by 3 lies on the cell's top and its texture repeats once a block")
    void upFaceTilesOnceABlock() {
        float[][] corners = PhysicalQuadGeometry.corners(merged(AppearanceGrid.Face.UP, 40, 3), 1);
        assertArrayEquals(new float[] {2, 4, 4, 0, 0}, corners[0]);
        assertArrayEquals(new float[] {42, 4, 4, 40, 0}, corners[1]);
        assertArrayEquals(new float[] {42, 4, 7, 40, 3}, corners[2]);
        assertArrayEquals(new float[] {2, 4, 7, 0, 3}, corners[3]);
    }

    @Test
    @DisplayName("a side face's texture stands upright, and the NORTH and EAST faces are not mirrored")
    void sideFacesUprightAndUnmirrored() {
        float[][] south = PhysicalQuadGeometry.corners(merged(AppearanceGrid.Face.SOUTH, 2, 5), 1);
        assertEquals(5f, south[0][4], "the bottom of a side face takes the texture's bottom");
        assertEquals(0f, south[3][4]);
        assertEquals(5f, south[0][2], "a SOUTH face lies on the cell's far side");
        float[][] north = PhysicalQuadGeometry.corners(merged(AppearanceGrid.Face.NORTH, 2, 5), 1);
        assertEquals(4f, north[0][2], "a NORTH face lies on the cell's near side");
        assertEquals(2f, north[0][3], "seen from the north, +x runs to the left");
        float[][] east = PhysicalQuadGeometry.corners(merged(AppearanceGrid.Face.EAST, 3, 1), 1);
        assertEquals(3f, east[0][0], "an EAST face lies on the cell's +x side");
        assertEquals(7f, east[1][2], "its first axis is z");
        assertEquals(3f, east[0][3]);
    }

    @Test
    @DisplayName("at LOD 1 the face lies on a two-block cell's side, still tiled once a block")
    void coarseCell() {
        float[][] up = PhysicalQuadGeometry.corners(merged(AppearanceGrid.Face.UP, 4, 2), 2);
        assertEquals(5f, up[0][1]);
        assertEquals(4f, up[2][3]);
        assertEquals(2f, up[2][4]);
        assertThrows(IllegalArgumentException.class, () -> PhysicalQuadGeometry.corners(merged(
                AppearanceGrid.Face.UP, 1, 1), 0));
    }

    @Test
    @DisplayName("sprite bounds travel as shorts, and a model's local position never reaches 1")
    void encodings() {
        assertEquals(0, PhysicalQuadGeometry.encode(0f));
        assertEquals(PhysicalQuadGeometry.SPRITE_SCALE, PhysicalQuadGeometry.encode(1f));
        assertEquals(PhysicalQuadGeometry.SPRITE_SCALE, PhysicalQuadGeometry.encode(3f));
        assertTrue(PhysicalQuadGeometry.local(0.5f, 0.25f, 0.5f) < 1f);
        assertEquals(0.5f, PhysicalQuadGeometry.local(0.375f, 0.25f, 0.5f), 1e-6);
        assertEquals(0f, PhysicalQuadGeometry.local(0.3f, 0.5f, 0.5f));
    }
}
