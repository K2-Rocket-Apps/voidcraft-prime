package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hologram's hull budget, in the instrument-mode style every Voidcraft benchmark uses: it asserts
 * bounded work — faces drawn per frame — rather than a wall-clock figure, and prints the timings it
 * saw so a run on real hardware leaves a record. The fixtures are the three the independent review
 * measured the old display against: an Endeavour-sized shell, a large decked hull inside the scan
 * cap, and the worst case the cap admits, a 64-cubed checkerboard.
 */
class SchematicMeshBudgetTest {

    @Test
    @DisplayName("at one block a cell the grid builds exactly the faces the reference set does")
    void gridMatchesTheReference() {
        Set<BlockCell> cells = new HashSet<>();
        for (int x = 0; x < 7; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 9; z++) {
                    if ((x * 7 + y * 3 + z * 5) % 4 != 0) {
                        cells.add(new BlockCell(x - 3, y + 60, z - 4));
                    }
                }
            }
        }
        SchematicVoxels voxels = voxelsOf(cells, SchematicPalette.Family.HULL);
        SchematicMesh.Hull hull = SchematicMesh.build(voxels, SchematicMesh.MAX_FACES);
        assertEquals(1, hull.cellSize());
        List<String> reference = new ArrayList<>();
        for (SchematicMesh.Face face : SchematicMesh.exposedFaces(cells)) {
            double[][] corners = face.corners();
            StringBuilder key = new StringBuilder();
            for (double[] corner : corners) {
                key.append(corner[0]).append(',').append(corner[1]).append(',').append(corner[2]).append(';');
            }
            reference.add(key.toString());
        }
        BlockCell min = voxels.extent().min();
        List<String> built = new ArrayList<>();
        for (int face = 0; face < hull.faces(); face++) {
            StringBuilder key = new StringBuilder();
            for (int corner = 0; corner < 4; corner++) {
                int at = face * 12 + corner * 3;
                key.append(min.x() + (double) hull.corners()[at]).append(',')
                        .append(min.y() + (double) hull.corners()[at + 1]).append(',')
                        .append(min.z() + (double) hull.corners()[at + 2]).append(';');
            }
            built.add(key.toString());
        }
        Collections.sort(reference);
        Collections.sort(built);
        assertEquals(reference, built);
    }

    @Test
    @DisplayName("an Endeavour-sized shell is drawn block for block, inside the budget")
    void shipSizedShellIsFull() {
        SchematicVoxels voxels = shell(27, 10, 48);
        long started = System.nanoTime();
        SchematicMesh.Hull hull = SchematicMesh.build(voxels, SchematicMesh.MAX_FACES);
        report("shell 27x10x48", voxels, hull, started);
        assertEquals(1, hull.cellSize());
        assertTrue(hull.faces() <= SchematicMesh.MAX_FACES);
    }

    @Test
    @DisplayName("a large decked hull and the worst checkerboard are coarsened to fit, never over budget")
    void largeHullsAreCoarsenedToFit() {
        SchematicVoxels decked = decked(40, 24, 256);
        long started = System.nanoTime();
        SchematicMesh.Hull hull = SchematicMesh.build(decked, SchematicMesh.MAX_FACES);
        report("decked 40x24x256", decked, hull, started);
        assertTrue(hull.faces() > 0 && hull.faces() <= SchematicMesh.MAX_FACES, "decked: " + hull.faces());
        assertTrue(hull.cellSize() > 1, "it had to coarsen");

        SchematicVoxels checker = new SchematicVoxels(BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(63, 63, 63)));
        for (int index = 0; index < checker.volume(); index++) {
            BlockCell cell = checker.cellAt(index);
            if ((cell.x() + cell.y() + cell.z()) % 2 == 0) {
                checker.set(index, SchematicPalette.Family.HULL);
            }
        }
        started = System.nanoTime();
        SchematicMesh.Hull worst = SchematicMesh.build(checker, SchematicMesh.MAX_FACES);
        report("checkerboard 64^3", checker, worst, started);
        assertTrue(worst.faces() > 0 && worst.faces() <= SchematicMesh.MAX_FACES, "checker: " + worst.faces());
    }

    @Test
    @DisplayName("coarsening does not wash a system out: a coarse cell holding a reactor glows as the reactor")
    void coarseningKeepsSystems() {
        SchematicVoxels decked = decked(40, 24, 256);
        // On the skin, where a coarse cell has faces to draw; one buried inside is marked by the
        // projection's own component marker, which coarsening does not touch.
        decked.set(new BlockCell(0, 5, 128), SchematicPalette.Family.POWER);
        SchematicMesh.Hull hull = SchematicMesh.build(decked, SchematicMesh.MAX_FACES);
        assertTrue(hull.cellSize() > 1);
        boolean found = false;
        for (int face = 0; face < hull.faces(); face++) {
            found |= hull.families()[face] == SchematicPalette.Family.POWER.ordinal();
        }
        assertTrue(found, "the reactor's coarse cell is drawn as power");
    }

    @Test
    @DisplayName("a grid never exceeds its cell cap, and shipyard coordinates keep their precision")
    void gridIsCappedAndPrecise() {
        BlockRegion far = BlockRegion.between(new BlockCell(-28_672_000, 60, 12_288_000),
                new BlockCell(-28_671_990, 64, 12_288_010));
        SchematicVoxels voxels = new SchematicVoxels(far);
        voxels.set(new BlockCell(-28_671_995, 62, 12_288_005), SchematicPalette.Family.HULL);
        SchematicMesh.Hull hull = SchematicMesh.build(voxels, SchematicMesh.MAX_FACES);
        assertEquals(6, hull.faces());
        float x = hull.corners()[0];
        assertTrue(x == Math.rint(x) && x >= 0 && x <= 11, "corners are stored relative to the extent: " + x);
        boolean refused = false;
        try {
            new SchematicVoxels(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(64, 64, 64)));
        } catch (IllegalArgumentException expected) {
            refused = true;
        }
        assertTrue(refused, "a grid past the cap is refused");
    }

    private static void report(String name, SchematicVoxels voxels, SchematicMesh.Hull hull, long started) {
        System.out.printf("[schematic-mesh] %s: %d occupied cells -> %d faces at %d-block cells in %.1f ms%n", name,
                voxels.occupiedCount(), hull.faces(), hull.cellSize(), (System.nanoTime() - started) / 1.0e6);
    }

    private static SchematicVoxels voxelsOf(Set<BlockCell> cells, SchematicPalette.Family family) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : cells) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        SchematicVoxels voxels = new SchematicVoxels(BlockRegion.between(new BlockCell(minX, minY, minZ),
                new BlockCell(maxX, maxY, maxZ)));
        for (BlockCell cell : cells) {
            voxels.set(cell, family);
        }
        return voxels;
    }

    /** A hollow box one block thick. */
    private static SchematicVoxels shell(int sx, int sy, int sz) {
        SchematicVoxels voxels = new SchematicVoxels(BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(sx - 1, sy - 1, sz - 1)));
        for (int index = 0; index < voxels.volume(); index++) {
            BlockCell cell = voxels.cellAt(index);
            if (cell.x() == 0 || cell.y() == 0 || cell.z() == 0 || cell.x() == sx - 1 || cell.y() == sy - 1
                    || cell.z() == sz - 1) {
                voxels.set(index, SchematicPalette.Family.HULL);
            }
        }
        return voxels;
    }

    /** A hull with a deck every four blocks and a bulkhead every eight, the review's large fixture. */
    private static SchematicVoxels decked(int sx, int sy, int sz) {
        SchematicVoxels voxels = new SchematicVoxels(BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(sx - 1, sy - 1, sz - 1)));
        for (int index = 0; index < voxels.volume(); index++) {
            BlockCell cell = voxels.cellAt(index);
            boolean skin = cell.x() == 0 || cell.y() == 0 || cell.z() == 0 || cell.x() == sx - 1 || cell.y() == sy - 1
                    || cell.z() == sz - 1;
            boolean deck = cell.y() % 4 == 0;
            boolean bulkhead = cell.z() % 8 == 0 && cell.x() % 5 != 2;
            boolean frame = (cell.x() % 6 == 0) && (cell.z() % 3 == 0);
            if (skin || deck || bulkhead || frame) {
                voxels.set(index, SchematicPalette.Family.HULL);
            }
        }
        return voxels;
    }
}
