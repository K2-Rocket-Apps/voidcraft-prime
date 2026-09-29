package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hologram's greedy mesher (ADR-0084): every exposed face covered exactly once and nothing else, flat
 * plates merged into single quads, the surface closed with its normals pointing out, and the feature edges
 * where it folds — across region boundaries, at one-block and coarse cells.
 */
class HullMesherTest {

    @Test
    @DisplayName("a lone block is six quads; a solid box is still six, each face merged whole")
    void boxesMergeToSixQuads() {
        List<Long> cube = quads(HullFixtures.voxels(HullFixtures.box(4, 4, 4, 4, 4, 4), (x, y, z) -> HullFixtures.HULL),
                1);
        assertEquals(6, cube.size());
        HullVoxels box = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 9, 9, 9), (x, y, z) -> HullFixtures.HULL);
        List<Long> quads = quads(box, 1);
        assertEquals(6, quads.size(), "a 10-cube shows six 10x10 plates");
        for (long quad : quads) {
            assertEquals(100, HullMesher.quadWidth(quad) * HullMesher.quadHeight(quad));
        }
    }

    @Test
    @DisplayName("a system block in a plate stays its own quad in its own family")
    void familiesAreNotMerged() {
        HullVoxels plate = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 9, 0, 9),
                (x, y, z) -> x == 4 && z == 4 ? HullFixtures.POWER : HullFixtures.HULL);
        List<Long> quads = quads(plate, 1);
        long power = quads.stream().filter(q -> HullMesher.quadFamily(q) == SchematicPalette.Family.POWER.ordinal())
                .count();
        assertEquals(2, power, "the reactor block's top and bottom; its sides are buried in the plate");
        assertTrue(quads.size() > 6, "the plate's top and bottom split round it: " + quads.size());
    }

    @Test
    @DisplayName("random hulls across region boundaries: every exposed face covered once, nothing else")
    void coversExactlyTheExposedFaces() {
        for (long seed = 1; seed <= 4; seed++) {
            BlockRegion extent = HullFixtures.box(-70, 3, 11, 75, 40, 150);
            HullVoxels voxels = HullFixtures.voxels(extent, HullFixtures.random(seed, 0.45));
            Coverage coverage = coverage(voxels, 1);
            assertEquals(coverage.exposed, coverage.area, "seed " + seed + ": quad area is the exposed face count");
            assertEquals(0, coverage.doubles, "seed " + seed + ": no face covered twice");
            assertEquals(0, coverage.wrong, "seed " + seed + ": no quad over a buried or empty face");
            assertTrue(coverage.quads < coverage.exposed, "seed " + seed + ": greedy merging saves quads");
        }
    }

    @Test
    @DisplayName("the surface is closed and faces outward: the divergence theorem gives back the volume")
    void closedWithOutwardNormals() {
        BlockRegion extent = HullFixtures.box(-20, 0, 0, 90, 30, 70);
        HullVoxels voxels = HullFixtures.voxels(extent, HullFixtures.random(9L, 0.6));
        long[] flux = new long[3];
        for (HullMesher.RegionMesh mesh : meshes(voxels, 1)) {
            for (long quad : mesh.quads()) {
                BlockFacing facing = HullMesher.quadFacing(quad);
                int axis = facing.stepX() != 0 ? 0 : facing.stepY() != 0 ? 1 : 2;
                int sign = facing.stepX() + facing.stepY() + facing.stepZ();
                int[] origin = {mesh.originX(), mesh.originY(), mesh.originZ()};
                int[] at = {HullMesher.quadX(quad), HullMesher.quadY(quad), HullMesher.quadZ(quad)};
                long area = (long) HullMesher.quadWidth(quad) * HullMesher.quadHeight(quad);
                flux[axis] += sign * area * (origin[axis] + at[axis]);
            }
        }
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(voxels.occupiedCount(), flux[axis], "axis " + axis + ": outward normals enclose the blocks");
        }
    }

    @Test
    @DisplayName("each quad is wound counter-clockwise seen from outside, so the cutaway can tell its back")
    void quadsAreWoundOutward() {
        HullVoxels voxels = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 20, 12, 20), HullFixtures.random(2L, 0.5));
        for (HullMesher.RegionMesh mesh : meshes(voxels, 1)) {
            ByteBuffer bytes = ByteBuffer.allocate(HologramVertices.faceBytes(mesh)).order(ByteOrder.nativeOrder());
            HologramVertices.writeFaces(mesh, bytes);
            bytes.flip();
            for (long quad : mesh.quads()) {
                float[][] p = new float[4][3];
                int alpha = 0;
                for (int v = 0; v < 4; v++) {
                    p[v][0] = bytes.getFloat();
                    p[v][1] = bytes.getFloat();
                    p[v][2] = bytes.getFloat();
                    bytes.get();
                    bytes.get();
                    bytes.get();
                    alpha = bytes.get() & 0xFF;
                    bytes.get();
                    bytes.get();
                    bytes.get();
                    bytes.get();
                }
                float[] a = {p[1][0] - p[0][0], p[1][1] - p[0][1], p[1][2] - p[0][2]};
                float[] b = {p[3][0] - p[0][0], p[3][1] - p[0][1], p[3][2] - p[0][2]};
                float[] n = {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
                BlockFacing facing = HullMesher.quadFacing(quad);
                double dot = n[0] * facing.stepX() + n[1] * facing.stepY() + n[2] * facing.stepZ();
                assertTrue(dot > 0, facing + " quad wound inward");
                assertEquals(HullMesher.quadFamily(quad), HologramVertices.familyOfAlpha(alpha));
            }
        }
    }

    @Test
    @DisplayName("feature edges: twelve on a lone block, joined into runs along a bar, concave in an L")
    void featureEdges() {
        List<Long> cube = edges(HullFixtures.voxels(HullFixtures.box(0, 0, 0, 0, 0, 0),
                (x, y, z) -> HullFixtures.HULL));
        assertEquals(12, cube.size());
        cube.forEach(edge -> assertEquals(HullMesher.CONVEX, HullMesher.edgeKind(edge)));
        List<Long> bar = edges(HullFixtures.voxels(HullFixtures.box(0, 0, 0, 5, 0, 0), (x, y, z) -> HullFixtures.HULL));
        assertEquals(12, bar.size(), "the four long edges are one segment each");
        assertEquals(4, bar.stream().filter(e -> HullMesher.edgeLength(e) == 6).count());
        // An L in the xy plane: one concave fold along z where the arms meet.
        List<Long> ell = edges(HullFixtures.voxels(HullFixtures.box(0, 0, 0, 1, 1, 0),
                (x, y, z) -> x == 1 && y == 1 ? 0 : HullFixtures.HULL));
        assertEquals(1, ell.stream().filter(e -> HullMesher.edgeKind(e) == HullMesher.CONCAVE).count());
        // A flat plate's interior grid lines are not edges: only its rim is.
        List<Long> plate = edges(HullFixtures.voxels(HullFixtures.box(0, 0, 0, 9, 0, 9),
                (x, y, z) -> HullFixtures.HULL));
        long length = plate.stream().mapToLong(HullMesher::edgeLength).sum();
        assertEquals(4 * 10 * 2 + 4, length, "top and bottom rims and the four short uprights");
    }

    @Test
    @DisplayName("an edge run crossing a region boundary is split, never lost or doubled")
    void edgesAcrossRegions() {
        HullVoxels bar = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 199, 0, 0), (x, y, z) -> HullFixtures.HULL);
        long length = 0;
        for (HullMesher.RegionMesh mesh : meshes(bar, 1)) {
            for (long edge : mesh.edges()) {
                if (HullMesher.edgeAxis(edge) == 0) {
                    length += HullMesher.edgeLength(edge);
                }
            }
        }
        assertEquals(4 * 200, length, "four edges 200 blocks long, in pieces");
    }

    @Test
    @DisplayName("coarse cells keep a system's family and cover the coarse surface exactly")
    void coarseCells() {
        BlockRegion extent = HullFixtures.box(0, 0, 0, 40, 40, 40);
        HullVoxels voxels = HullFixtures.voxels(extent,
                (x, y, z) -> x == 20 && y == 40 && z == 20 ? HullFixtures.POWER : HullFixtures.HULL);
        List<Long> quads = quads(voxels, 2);
        assertTrue(quads.stream().anyMatch(q -> HullMesher.quadFamily(q) == SchematicPalette.Family.POWER.ordinal()),
                "the reactor's coarse cell is drawn as power");
        Coverage coarse = coverage(HullFixtures.voxels(HullFixtures.box(-9, 0, 5, 150, 20, 90),
                HullFixtures.random(4L, 0.5)), 2);
        assertEquals(coarse.exposed, coarse.area);
        assertEquals(0, coarse.doubles);
    }

    // ---------------------------------------------------------------------------------------------

    private static List<HullMesher.RegionMesh> meshes(HullVoxels voxels, int cellSize) {
        int[] regions = HullMesher.regionsOf(voxels, cellSize);
        HullMesher.Scratch scratch = new HullMesher.Scratch();
        List<HullMesher.RegionMesh> meshes = new ArrayList<>();
        for (int rx = 0; rx < regions[0]; rx++) {
            for (int ry = 0; ry < regions[1]; ry++) {
                for (int rz = 0; rz < regions[2]; rz++) {
                    meshes.add(HullMesher.mesh(voxels, cellSize, rx, ry, rz, scratch));
                }
            }
        }
        return meshes;
    }

    private static List<Long> quads(HullVoxels voxels, int cellSize) {
        List<Long> quads = new ArrayList<>();
        for (HullMesher.RegionMesh mesh : meshes(voxels, cellSize)) {
            for (long quad : mesh.quads()) {
                quads.add(quad);
            }
        }
        return quads;
    }

    private static List<Long> edges(HullVoxels voxels) {
        List<Long> edges = new ArrayList<>();
        for (HullMesher.RegionMesh mesh : meshes(voxels, 1)) {
            for (long edge : mesh.edges()) {
                edges.add(edge);
            }
        }
        return edges;
    }

    private static final class Coverage {
        long exposed;
        long area;
        long doubles;
        long wrong;
        long quads;
    }

    /** Rasterises every quad back to unit faces of mesh cells and checks them against a brute-force count. */
    private static Coverage coverage(HullVoxels voxels, int cellSize) {
        int[] cells = HullMesher.cellsOf(voxels, cellSize);
        boolean[] filled = new boolean[cells[0] * cells[1] * cells[2]];
        for (int x = 0; x < voxels.sizeX(); x++) {
            for (int y = 0; y < voxels.sizeY(); y++) {
                for (int z = 0; z < voxels.sizeZ(); z++) {
                    if (voxels.occupied(x, y, z)) {
                        filled[((x / cellSize) * cells[1] + y / cellSize) * cells[2] + z / cellSize] = true;
                    }
                }
            }
        }
        Coverage coverage = new Coverage();
        for (int x = 0; x < cells[0]; x++) {
            for (int y = 0; y < cells[1]; y++) {
                for (int z = 0; z < cells[2]; z++) {
                    if (!at(filled, cells, x, y, z)) {
                        continue;
                    }
                    for (BlockFacing side : BlockFacing.values()) {
                        if (!at(filled, cells, x + side.stepX(), y + side.stepY(), z + side.stepZ())) {
                            coverage.exposed++;
                        }
                    }
                }
            }
        }
        BitSet[] covered = new BitSet[6];
        for (int i = 0; i < 6; i++) {
            covered[i] = new BitSet();
        }
        for (HullMesher.RegionMesh mesh : meshes(voxels, cellSize)) {
            for (long quad : mesh.quads()) {
                coverage.quads++;
                BlockFacing facing = HullMesher.quadFacing(quad);
                int axis = facing.stepX() != 0 ? 0 : facing.stepY() != 0 ? 1 : 2;
                int sign = facing.stepX() + facing.stepY() + facing.stepZ();
                int[] base = {mesh.originX() + HullMesher.quadX(quad), mesh.originY() + HullMesher.quadY(quad),
                    mesh.originZ() + HullMesher.quadZ(quad)};
                for (int du = 0; du < HullMesher.quadWidth(quad); du++) {
                    for (int dv = 0; dv < HullMesher.quadHeight(quad); dv++) {
                        int[] cell = base.clone();
                        cell[(axis + 1) % 3] += du;
                        cell[(axis + 2) % 3] += dv;
                        if (sign > 0) {
                            cell[axis]--;
                        }
                        coverage.area++;
                        if (!at(filled, cells, cell[0], cell[1], cell[2]) || at(filled, cells,
                                cell[0] + facing.stepX(), cell[1] + facing.stepY(), cell[2] + facing.stepZ())) {
                            coverage.wrong++;
                        }
                        int key = (cell[0] * cells[1] + cell[1]) * cells[2] + cell[2];
                        if (covered[facing.ordinal()].get(key)) {
                            coverage.doubles++;
                        }
                        covered[facing.ordinal()].set(key);
                    }
                }
            }
        }
        return coverage;
    }

    private static boolean at(boolean[] filled, int[] cells, int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < cells[0] && y < cells[1] && z < cells[2]
                && filled[(x * cells[1] + y) * cells[2] + z];
    }
}
