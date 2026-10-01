package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Arrays;
import java.util.Objects;

/**
 * The hologram's surface, one region of the hull at a time: every face of a block with nothing on its
 * far side, merged greedily into as few rectangles as the hull's own flat plates allow, and the
 * feature edges where that surface folds (ADR-0084).
 *
 * <p><b>Greedy meshing.</b> For each of the six directions and each layer across it, the faces that
 * layer shows are laid out as a mask of family codes and swept into maximal rectangles of one family:
 * a deck plate two hundred blocks long becomes one quad, not two hundred, while a reactor set into it
 * stays its own quad in its own colour. Every quad keeps its outward direction, so it is lit by its
 * normal and can be told front from back.
 *
 * <p><b>Feature edges.</b> A grid edge is a feature edge where the four cells around it are not one
 * flat surface: one or three of them filled (a convex or a concave fold), or two across a diagonal.
 * Runs of such edges along a line are joined into one segment. The hologram draws them as crisp lines
 * where they are resolvable; a greedy quad's own borders are not edges of the ship and are never drawn.
 *
 * <p><b>Regions.</b> The hull is meshed in cubes of {@link #regionCells} mesh cells, each read with a
 * one-cell halo so a face on its boundary is decided by the block beyond it, and each owning its own
 * faces and edges exactly once. A change to the blocks therefore rebuilds only the regions it touches.
 * A mesh cell is {@code cellSize} blocks a side; above one, a coarse cell is filled when any block in
 * it is, and takes the family of a system block before plain hull, so coarsening never hides where a
 * system is.
 *
 * <p>Everything here is pure and allocation-bounded: a worker thread keeps one {@link Scratch} and
 * reuses it for every region.
 */
public final class HullMesher {

    /** A region's edge in mesh cells when a cell is one or two blocks. */
    public static final int REGION = 64;

    /** A region's edge in blocks when a cell is larger, so a region's read stays bounded. */
    public static final int REGION_BLOCKS = 128;

    /** The coarsest cell a hull is meshed from, in blocks a side. */
    public static final int MAX_CELL_SIZE = 8;

    /** A convex fold: one of the four cells round the edge filled. */
    public static final int CONVEX = 0;

    /** A concave fold: three filled. */
    public static final int CONCAVE = 1;

    /** Two filled across the diagonal: two edges meeting at one line. */
    public static final int DIAGONAL = 2;

    private static final BlockFacing[] FACINGS = BlockFacing.values();
    private static final int HULL = SchematicPalette.Family.HULL.ordinal() + 1;

    private HullMesher() {
    }

    /**
     * One region's surface.
     *
     * @param cellSize the edge of a mesh cell, in blocks
     * @param originX the region's least mesh cell along x
     * @param originY along y
     * @param originZ along z
     * @param quads the quads, packed ({@link #quadX} and its siblings read them)
     * @param edges the feature edges, packed ({@link #edgeU} and its siblings read them)
     */
    public record RegionMesh(int cellSize, int originX, int originY, int originZ, long[] quads, long[] edges) {

        public RegionMesh {
            Objects.requireNonNull(quads, "quads");
            Objects.requireNonNull(edges, "edges");
        }

        /** @return whether the region shows nothing */
        public boolean isEmpty() {
            return quads.length == 0 && edges.length == 0;
        }
    }

    /** A worker's reusable buffers: one region's cells, a face mask and the growing output. */
    public static final class Scratch {

        private byte[] dense = new byte[0];
        private byte[] fine = new byte[0];
        private final byte[] section = new byte[HullVoxels.SECTION_CELLS];
        private final int[] mask = new int[REGION * REGION];
        private long[] quads = new long[4_096];
        private long[] edges = new long[4_096];
        private int quadCount;
        private int edgeCount;

        private void quad(long packed) {
            if (quadCount == quads.length) {
                quads = Arrays.copyOf(quads, quads.length * 2);
            }
            quads[quadCount++] = packed;
        }

        private void edge(long packed) {
            if (edgeCount == edges.length) {
                edges = Arrays.copyOf(edges, edges.length * 2);
            }
            edges[edgeCount++] = packed;
        }
    }

    /**
     * @param cellSize a mesh cell's edge in blocks
     * @return a region's edge in mesh cells at that size
     */
    public static int regionCells(int cellSize) {
        checkCellSize(cellSize);
        return cellSize <= 2 ? REGION : REGION_BLOCKS / cellSize;
    }

    /**
     * @param voxels the blocks
     * @param cellSize a mesh cell's edge in blocks
     * @return how many mesh cells the extent spans along x, y and z
     */
    public static int[] cellsOf(HullVoxels voxels, int cellSize) {
        checkCellSize(cellSize);
        return new int[] {ceil(voxels.sizeX(), cellSize), ceil(voxels.sizeY(), cellSize),
            ceil(voxels.sizeZ(), cellSize)};
    }

    /**
     * @param voxels the blocks
     * @param cellSize a mesh cell's edge in blocks
     * @return how many regions the extent spans along x, y and z
     */
    public static int[] regionsOf(HullVoxels voxels, int cellSize) {
        int[] cells = cellsOf(voxels, cellSize);
        int region = regionCells(cellSize);
        return new int[] {ceil(cells[0], region), ceil(cells[1], region), ceil(cells[2], region)};
    }

    /**
     * Meshes one region.
     *
     * @param voxels the blocks, frozen or owned by the caller
     * @param cellSize a mesh cell's edge in blocks: 1, 2, 4 or 8
     * @param regionX the region's index along x
     * @param regionY along y
     * @param regionZ along z
     * @param scratch the calling thread's buffers
     * @return the region's quads and edges
     */
    public static RegionMesh mesh(HullVoxels voxels, int cellSize, int regionX, int regionY, int regionZ,
            Scratch scratch) {
        Objects.requireNonNull(voxels, "voxels");
        Objects.requireNonNull(scratch, "scratch");
        int[] cells = cellsOf(voxels, cellSize);
        int region = regionCells(cellSize);
        int ox = regionX * region;
        int oy = regionY * region;
        int oz = regionZ * region;
        if (regionX < 0 || regionY < 0 || regionZ < 0 || ox >= cells[0] || oy >= cells[1] || oz >= cells[2]) {
            throw new IllegalArgumentException("no region " + regionX + "," + regionY + "," + regionZ);
        }
        int[] n = {Math.min(region, cells[0] - ox), Math.min(region, cells[1] - oy), Math.min(region, cells[2] - oz)};
        boolean[] last = {ox + n[0] == cells[0], oy + n[1] == cells[1], oz + n[2] == cells[2]};
        scratch.quadCount = 0;
        scratch.edgeCount = 0;
        if (fill(voxels, cellSize, ox, oy, oz, n, scratch)) {
            faces(n, scratch);
            edges(n, last, scratch);
        }
        return new RegionMesh(cellSize, ox, oy, oz, Arrays.copyOf(scratch.quads, scratch.quadCount),
                Arrays.copyOf(scratch.edges, scratch.edgeCount));
    }

    /**
     * Reads the region and its halo into the dense array.
     *
     * @return whether any cell of it is filled
     */
    private static boolean fill(HullVoxels voxels, int cellSize, int ox, int oy, int oz, int[] n, Scratch scratch) {
        int nx = n[0] + 2;
        int ny = n[1] + 2;
        int nz = n[2] + 2;
        int volume = nx * ny * nz;
        if (scratch.dense.length < volume) {
            scratch.dense = new byte[volume];
        }
        if (cellSize == 1) {
            voxels.copyBox(ox - 1, oy - 1, oz - 1, nx, ny, nz, scratch.dense, scratch.section);
            return anyFilled(scratch.dense, volume);
        }
        int fx = nx * cellSize;
        int fy = ny * cellSize;
        int fz = nz * cellSize;
        int fineVolume = fx * fy * fz;
        if (scratch.fine.length < fineVolume) {
            scratch.fine = new byte[fineVolume];
        }
        voxels.copyBox((ox - 1) * cellSize, (oy - 1) * cellSize, (oz - 1) * cellSize, fx, fy, fz, scratch.fine,
                scratch.section);
        if (!anyFilled(scratch.fine, fineVolume)) {
            Arrays.fill(scratch.dense, 0, volume, (byte) 0);
            return false;
        }
        byte[] fine = scratch.fine;
        boolean any = false;
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    int best = 0;
                    for (int dx = 0; dx < cellSize; dx++) {
                        for (int dy = 0; dy < cellSize; dy++) {
                            int at = ((x * cellSize + dx) * fy + y * cellSize + dy) * fz + z * cellSize;
                            for (int dz = 0; dz < cellSize; dz++) {
                                int code = fine[at + dz];
                                if (code != 0 && (best == 0 || code != HULL && (best == HULL || code > best))) {
                                    best = code;
                                }
                            }
                        }
                    }
                    scratch.dense[(x * ny + y) * nz + z] = (byte) best;
                    any |= best != 0;
                }
            }
        }
        return any;
    }

    private static boolean anyFilled(byte[] cells, int length) {
        for (int i = 0; i < length; i++) {
            if (cells[i] != 0) {
                return true;
            }
        }
        return false;
    }

    /** Every exposed face of the region, swept into rectangles of one family. */
    private static void faces(int[] n, Scratch scratch) {
        byte[] dense = scratch.dense;
        int[] stride = {(n[1] + 2) * (n[2] + 2), n[2] + 2, 1};
        int[] mask = scratch.mask;
        for (BlockFacing facing : FACINGS) {
            int axis = axisOf(facing);
            int sign = facing.stepX() + facing.stepY() + facing.stepZ();
            int ua = (axis + 1) % 3;
            int va = (axis + 2) % 3;
            int nu = n[ua];
            int nv = n[va];
            int beyond = sign * stride[axis];
            for (int k = 0; k < n[axis]; k++) {
                boolean any = false;
                for (int v = 0; v < nv; v++) {
                    for (int u = 0; u < nu; u++) {
                        int at = (k + 1) * stride[axis] + (u + 1) * stride[ua] + (v + 1) * stride[va];
                        int code = dense[at];
                        int face = code != 0 && dense[at + beyond] == 0 ? code : 0;
                        mask[v * nu + u] = face;
                        any |= face != 0;
                    }
                }
                if (any) {
                    sweep(mask, nu, nv, axis, sign > 0 ? k + 1 : k, facing, scratch);
                }
            }
        }
    }

    /** Sweeps one layer's mask into maximal rectangles, clearing it as it goes. */
    private static void sweep(int[] mask, int nu, int nv, int axis, int plane, BlockFacing facing, Scratch scratch) {
        for (int v = 0; v < nv; v++) {
            for (int u = 0; u < nu; ) {
                int code = mask[v * nu + u];
                if (code == 0) {
                    u++;
                    continue;
                }
                int width = 1;
                while (u + width < nu && mask[v * nu + u + width] == code) {
                    width++;
                }
                int height = 1;
                grow:
                while (v + height < nv) {
                    int row = (v + height) * nu;
                    for (int i = 0; i < width; i++) {
                        if (mask[row + u + i] != code) {
                            break grow;
                        }
                    }
                    height++;
                }
                for (int j = 0; j < height; j++) {
                    Arrays.fill(mask, (v + j) * nu + u, (v + j) * nu + u + width, 0);
                }
                // The (u, v) plane is right-handed about the normal's axis: x -> (y, z), y -> (z, x), z -> (x, y).
                long packed = switch (axis) {
                    case 0 -> packQuad(plane, u, v, width, height, facing, code - 1);
                    case 1 -> packQuad(v, plane, u, width, height, facing, code - 1);
                    default -> packQuad(u, v, plane, width, height, facing, code - 1);
                };
                scratch.quad(packed);
                u += width;
            }
        }
    }

    /** Every feature edge the region owns, joined into runs along each line. */
    private static void edges(int[] n, boolean[] last, Scratch scratch) {
        byte[] dense = scratch.dense;
        int[] stride = {(n[1] + 2) * (n[2] + 2), n[2] + 2, 1};
        for (int axis = 0; axis < 3; axis++) {
            int ua = (axis + 1) % 3;
            int va = (axis + 2) % 3;
            int uLines = n[ua] + (last[ua] ? 1 : 0);
            int vLines = n[va] + (last[va] ? 1 : 0);
            int su = stride[ua];
            int sv = stride[va];
            for (int u = 0; u < uLines; u++) {
                for (int v = 0; v < vLines; v++) {
                    int runStart = -1;
                    int runKind = -1;
                    for (int k = 0; k <= n[axis]; k++) {
                        int kind = -1;
                        if (k < n[axis]) {
                            // The cells round the line: (u-1, v-1), (u, v-1), (u-1, v), (u, v) in halo terms.
                            int at = (k + 1) * stride[axis] + u * su + v * sv;
                            boolean o00 = dense[at] != 0;
                            boolean o10 = dense[at + su] != 0;
                            boolean o01 = dense[at + sv] != 0;
                            boolean o11 = dense[at + su + sv] != 0;
                            int filled = (o00 ? 1 : 0) + (o10 ? 1 : 0) + (o01 ? 1 : 0) + (o11 ? 1 : 0);
                            if (filled == 1) {
                                kind = CONVEX;
                            } else if (filled == 3) {
                                kind = CONCAVE;
                            } else if (filled == 2 && o00 == o11) {
                                kind = DIAGONAL;
                            }
                        }
                        if (kind != runKind) {
                            if (runKind >= 0) {
                                long packed = switch (axis) {
                                    case 0 -> packEdge(runStart, u, v, axis, k - runStart, runKind);
                                    case 1 -> packEdge(v, runStart, u, axis, k - runStart, runKind);
                                    default -> packEdge(u, v, runStart, axis, k - runStart, runKind);
                                };
                                scratch.edge(packed);
                            }
                            runStart = k;
                            runKind = kind;
                        }
                    }
                }
            }
        }
    }

    private static int axisOf(BlockFacing facing) {
        return facing.stepX() != 0 ? 0 : facing.stepY() != 0 ? 1 : 2;
    }

    private static void checkCellSize(int cellSize) {
        if (cellSize != 1 && cellSize != 2 && cellSize != 4 && cellSize != 8) {
            throw new IllegalArgumentException("a mesh cell is 1, 2, 4 or 8 blocks, not " + cellSize);
        }
    }

    private static int ceil(int value, int divisor) {
        return (value + divisor - 1) / divisor;
    }

    // ---------------------------------------------------------------------------------------------
    // Packing. A quad is its least corner in region-local mesh cells, its extent along the two axes
    // after its normal's (u then v, right-handed), its facing and its family; an edge is its least end,
    // its axis, its length in cells and its kind. Seven bits a coordinate holds 0 to 127.

    /**
     * @param x the quad's least corner, region-local mesh cells
     * @param y its y
     * @param z its z
     * @param width its extent along the first axis after its normal's
     * @param height its extent along the second
     * @param facing its outward direction
     * @param family its family's ordinal
     * @return the quad, packed
     */
    public static long packQuad(int x, int y, int z, int width, int height, BlockFacing facing, int family) {
        return (long) x | (long) y << 7 | (long) z << 14 | (long) width << 21 | (long) height << 28
                | (long) facing.ordinal() << 35 | (long) family << 38;
    }

    /** @return a packed quad's least corner x, region-local mesh cells */
    public static int quadX(long quad) {
        return (int) (quad & 127);
    }

    /** @return its least corner y */
    public static int quadY(long quad) {
        return (int) (quad >>> 7 & 127);
    }

    /** @return its least corner z */
    public static int quadZ(long quad) {
        return (int) (quad >>> 14 & 127);
    }

    /** @return its extent along the first axis after its normal's */
    public static int quadWidth(long quad) {
        return (int) (quad >>> 21 & 127);
    }

    /** @return its extent along the second */
    public static int quadHeight(long quad) {
        return (int) (quad >>> 28 & 127);
    }

    /** @return its outward direction */
    public static BlockFacing quadFacing(long quad) {
        return FACINGS[(int) (quad >>> 35 & 7)];
    }

    /** @return its family's ordinal */
    public static int quadFamily(long quad) {
        return (int) (quad >>> 38 & 15);
    }

    /**
     * @param x the edge's least end, region-local mesh cells
     * @param y its y
     * @param z its z
     * @param axis the axis it runs along: 0 x, 1 y, 2 z
     * @param length its length in mesh cells
     * @param kind {@link #CONVEX}, {@link #CONCAVE} or {@link #DIAGONAL}
     * @return the edge, packed
     */
    public static long packEdge(int x, int y, int z, int axis, int length, int kind) {
        return (long) x | (long) y << 7 | (long) z << 14 | (long) axis << 21 | (long) length << 23
                | (long) kind << 30;
    }

    /** @return a packed edge's least end x, region-local mesh cells */
    public static int edgeX(long edge) {
        return (int) (edge & 127);
    }

    /** @return its least end y */
    public static int edgeY(long edge) {
        return (int) (edge >>> 7 & 127);
    }

    /** @return its least end z */
    public static int edgeZ(long edge) {
        return (int) (edge >>> 14 & 127);
    }

    /** @return the axis it runs along */
    public static int edgeAxis(long edge) {
        return (int) (edge >>> 21 & 3);
    }

    /** @return its length in mesh cells */
    public static int edgeLength(long edge) {
        return (int) (edge >>> 23 & 127);
    }

    /** @return its kind */
    public static int edgeKind(long edge) {
        return (int) (edge >>> 30 & 3);
    }
}
