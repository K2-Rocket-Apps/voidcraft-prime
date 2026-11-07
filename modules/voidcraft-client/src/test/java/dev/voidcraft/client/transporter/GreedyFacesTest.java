package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 6.4: greedy meshing and the baked ambient occlusion of the Physical hologram. */
class GreedyFacesTest {

    private static long area(List<GreedyFaces.Merged> faces, AppearanceGrid.Face face) {
        return faces.stream().filter(merged -> merged.face() == face)
                .mapToLong(merged -> (long) merged.width() * merged.height()).sum();
    }

    @Test
    @DisplayName("a 40 by 1 by 8 slab of one plate is one quad a side, covering exactly what the faces did")
    void aSlabIsSixQuads() {
        AppearanceGrid grid = new AppearanceGrid(40, 1, 8);
        for (int x = 0; x < 40; x++) {
            for (int z = 0; z < 8; z++) {
                grid.set(x, 0, z, 7);
            }
        }
        List<AppearanceGrid.Quad> quads = grid.faces(0, 100_000);
        List<GreedyFaces.Merged> merged = GreedyFaces.merge(grid, quads, 0);
        for (AppearanceGrid.Face face : AppearanceGrid.Face.values()) {
            long cells = quads.stream().filter(quad -> quad.face() == face).count();
            assertEquals(cells, area(merged, face), face + " covers the same cells");
        }
        assertEquals(1, merged.stream().filter(face -> face.face() == AppearanceGrid.Face.UP).count(),
                "the top is one quad");
        GreedyFaces.Merged top = merged.stream().filter(face -> face.face() == AppearanceGrid.Face.UP).findFirst()
                .orElseThrow();
        assertEquals(40, top.width());
        assertEquals(8, top.height());
        assertTrue(merged.size() < quads.size() / 10, merged.size() + " quads for " + quads.size() + " faces");
    }

    @Test
    @DisplayName("two appearances never merge; a face in a corner keeps its occlusion and stays one block")
    void appearancesAndOcclusion() {
        AppearanceGrid grid = new AppearanceGrid(3, 3, 3);
        grid.set(0, 0, 0, 1);
        grid.set(1, 0, 0, 2);
        grid.set(0, 1, 1, 1);
        List<GreedyFaces.Merged> merged = GreedyFaces.merge(grid, grid.faces(0, 1_000), 0);
        assertTrue(merged.stream().noneMatch(face -> face.width() > 1 && face.face() == AppearanceGrid.Face.UP
                && face.y() == 0), "plate 1 and plate 2 side by side are not one quad");
        GreedyFaces.Merged shaded = merged.stream().filter(face -> face.face() == AppearanceGrid.Face.UP
                && face.x() == 0 && face.y() == 0 && face.z() == 0).findFirst().orElseThrow();
        int[] occlusion = shaded.occlusion();
        assertTrue(occlusion[2] > 0 || occlusion[3] > 0, "the block over its far edge darkens two corners");
        assertEquals(1, shaded.width());
        assertArrayEquals(new float[] {1f, 1f, 1f, 1f}, GreedyFaces.merge(grid, grid.faces(1, 1_000), 1).get(0)
                .light(), "no occlusion is baked above LOD 0");
    }

    @Test
    @DisplayName("glass faces stay after the opaque ones")
    void glassLast() {
        AppearanceGrid grid = new AppearanceGrid(2, 1, 1);
        grid.set(0, 0, 0, 3);
        grid.set(1, 0, 0, 4);
        grid.markSeeThrough(4);
        List<GreedyFaces.Merged> merged = GreedyFaces.merge(grid, grid.faces(0, 100), 0);
        boolean seenGlass = false;
        for (GreedyFaces.Merged face : merged) {
            if (face.key() == 4) {
                seenGlass = true;
            } else {
                assertTrue(!seenGlass, "an opaque face after glass");
            }
        }
        assertTrue(seenGlass);
    }

    @Test
    @DisplayName("a model block is never merged, and at LOD 0 the faces behind it show")
    void modelBlocks() {
        AppearanceGrid grid = new AppearanceGrid(4, 1, 1);
        for (int x = 0; x < 4; x++) {
            grid.set(x, 0, 0, x == 1 ? 9 : 7);
        }
        grid.markModel(9);
        List<AppearanceGrid.Quad> quads = grid.faces(0, 1_000);
        assertTrue(quads.stream().anyMatch(quad -> quad.face() == AppearanceGrid.Face.EAST && quad.x() == 0),
                "the plate's face against the console shows, since a console does not fill its cell");
        assertTrue(quads.stream().anyMatch(quad -> quad.face() == AppearanceGrid.Face.WEST && quad.x() == 2));
        List<GreedyFaces.Merged> merged = GreedyFaces.merge(grid, quads, 0);
        assertTrue(merged.stream().filter(face -> face.key() == 9).allMatch(face -> face.width() == 1
                && face.height() == 1), "every face of the model block stays its own");
        AppearanceGrid copy = grid.copy();
        assertTrue(copy.isModel(9), "the mark survives the worker's copy");
        assertTrue(grid.faces(1, 1_000).stream().noneMatch(quad -> quad.face() == AppearanceGrid.Face.EAST
                && quad.x() == 0 && quad.size() == 2 && quad.key() == 0), "no extra faces above LOD 0");
    }
}
