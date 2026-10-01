package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hologram's block store (ADR-0084): exact at one block a cell over a shipyard extent, canonical so a
 * rescan can compare it section by section, frozen once built, and small enough to hold the Cosco's
 * twenty-one million cells in a few megabytes.
 */
class HullVoxelsTest {

    @Test
    @DisplayName("every cell reads back what was written, far out in the shipyard and across section edges")
    void cellsReadBack() {
        BlockRegion extent = HullFixtures.box(-28_672_013, 60, 12_288_005, -28_671_975, 91, 12_288_047);
        HullFixtures.Shape shape = HullFixtures.random(7L, 0.4);
        HullVoxels voxels = HullFixtures.voxels(extent, shape);
        long occupied = 0;
        for (int x = -1; x <= voxels.sizeX(); x++) {
            for (int y = -1; y <= voxels.sizeY(); y++) {
                for (int z = -1; z <= voxels.sizeZ(); z++) {
                    boolean inside = x >= 0 && y >= 0 && z >= 0 && x < voxels.sizeX() && y < voxels.sizeY()
                            && z < voxels.sizeZ();
                    int expected = inside ? shape.code(extent.min().x() + x, extent.min().y() + y,
                            extent.min().z() + z) : 0;
                    assertEquals(expected, voxels.code(x, y, z), "cell " + x + "," + y + "," + z);
                    if (expected != 0) {
                        occupied++;
                    }
                }
            }
        }
        assertEquals(occupied, voxels.occupiedCount());
        assertTrue(occupied > 1_000, "the fixture is not empty");
    }

    @Test
    @DisplayName("a section's cells outside the extent are never stored")
    void clipsToTheExtent() {
        BlockRegion extent = HullFixtures.box(3, 3, 3, 5, 5, 5);
        HullVoxels voxels = new HullVoxels(extent);
        byte[] full = new byte[HullVoxels.SECTION_CELLS];
        java.util.Arrays.fill(full, (byte) HullFixtures.HULL);
        voxels.putSection(0, 0, 0, full);
        assertEquals(27, voxels.occupiedCount(), "only the 3x3x3 extent is kept");
    }

    @Test
    @DisplayName("a copied box matches the cells one by one, nothing outside the extent")
    void copyBoxMatches() {
        BlockRegion extent = HullFixtures.box(-40, 0, 7, 30, 37, 70);
        HullVoxels voxels = HullFixtures.voxels(extent, HullFixtures.random(3L, 0.5));
        int nx = 45;
        int ny = 20;
        int nz = 33;
        byte[] out = new byte[nx * ny * nz];
        byte[] scratch = new byte[HullVoxels.SECTION_CELLS];
        for (int[] origin : new int[][] {{-3, -2, -1}, {10, 5, 20}, {60, 30, 50}}) {
            voxels.copyBox(origin[0], origin[1], origin[2], nx, ny, nz, out, scratch);
            for (int x = 0; x < nx; x++) {
                for (int y = 0; y < ny; y++) {
                    for (int z = 0; z < nz; z++) {
                        assertEquals(voxels.code(origin[0] + x, origin[1] + y, origin[2] + z),
                                out[(x * ny + y) * nz + z]);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("sections compare equal exactly when their cells are equal, however they were written")
    void canonicalSections() {
        BlockRegion extent = HullFixtures.box(0, 0, 0, 47, 31, 47);
        HullFixtures.Shape shape = HullFixtures.random(11L, 0.3);
        HullVoxels a = HullFixtures.voxels(extent, shape);
        HullVoxels b = new HullVoxels(extent);
        // Written cell by cell, in reverse, rather than section by section.
        for (int x = 47; x >= 0; x--) {
            for (int y = 31; y >= 0; y--) {
                for (int z = 47; z >= 0; z--) {
                    int code = shape.code(x, y, z);
                    if (code != 0) {
                        b.set(new BlockCell(x, y, z), SchematicPalette.Family.values()[code - 1]);
                    }
                }
            }
        }
        for (int section = 0; section < a.sectionCount(); section++) {
            assertTrue(a.sameSection(b, section), "section " + section);
        }
        b.set(new BlockCell(20, 20, 20), shape.code(20, 20, 20) == 0 ? SchematicPalette.Family.HULL : null);
        int changed = 0;
        for (int section = 0; section < a.sectionCount(); section++) {
            if (!a.sameSection(b, section)) {
                changed++;
            }
        }
        assertEquals(1, changed, "one cell changes one section");
    }

    @Test
    @DisplayName("a frozen store refuses every write")
    void frozenRefusesWrites() {
        HullVoxels voxels = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 3, 3, 3), (x, y, z) -> HullFixtures.HULL);
        assertTrue(voxels.frozen());
        assertThrows(IllegalStateException.class,
                () -> voxels.putSection(0, 0, 0, new byte[HullVoxels.SECTION_CELLS]));
        assertThrows(IllegalStateException.class, () -> voxels.set(new BlockCell(1, 1, 1), null));
    }

    @Test
    @DisplayName("600 x 300 x 600 at one block a cell fits; past a side of 1,024 or 2^27 cells does not")
    void theExtentItCovers() {
        assertTrue(HullVoxels.fits(HullFixtures.box(0, 0, 0, 599, 299, 599)));
        assertTrue(HullVoxels.fits(HullFixtures.coscoExtent()));
        assertFalse(HullVoxels.fits(HullFixtures.box(0, 0, 0, 1_024, 3, 3)));
        assertFalse(HullVoxels.fits(HullFixtures.box(0, 0, 0, 1_000, 400, 400)));
        assertThrows(IllegalArgumentException.class, () -> new HullVoxels(HullFixtures.box(0, 0, 0, 1_100, 1, 1)));
        HullVoxels empty = new HullVoxels(HullFixtures.box(0, 0, 0, 599, 299, 599));
        assertTrue(empty.memoryBytes() < 512 * 1024, "an empty 600x300x600 store is its section table: "
                + empty.memoryBytes());
    }

    @Test
    @DisplayName("a million-block hull over the Cosco's extent stays within a few megabytes")
    void coscoSizedMemory() {
        HullVoxels voxels = HullFixtures.voxels(HullFixtures.coscoExtent(), HullFixtures.coscoLike());
        long cells = (long) voxels.sizeX() * voxels.sizeY() * voxels.sizeZ();
        System.out.printf("[hologram-voxels] cosco-sized: %d cells, %d blocks, %d sections, %.2f MB%n", cells,
                voxels.occupiedCount(), voxels.sectionCount(), voxels.memoryBytes() / 1.0e6);
        assertEquals(21_702_408L, cells, "the Cosco's own extent");
        assertTrue(voxels.occupiedCount() > 800_000, "about a million blocks: " + voxels.occupiedCount());
        assertTrue(voxels.memoryBytes() < 8L * 1024 * 1024, "within 8 MB: " + voxels.memoryBytes());
        assertTrue(voxels.memoryBytes() < cells / 2, "less than half a byte a cell");
    }

    @Test
    @DisplayName("layer counts add up each horizontal layer")
    void layerCounts() {
        BlockRegion extent = HullFixtures.box(-5, 17, 2, 29, 50, 40);
        HullFixtures.Shape shape = HullFixtures.random(5L, 0.35);
        HullVoxels voxels = HullFixtures.voxels(extent, shape);
        long[] expected = new long[voxels.sizeY()];
        for (int x = 0; x < voxels.sizeX(); x++) {
            for (int y = 0; y < voxels.sizeY(); y++) {
                for (int z = 0; z < voxels.sizeZ(); z++) {
                    if (voxels.occupied(x, y, z)) {
                        expected[y]++;
                    }
                }
            }
        }
        assertArrayEquals(expected, voxels.layerCounts());
    }
}
