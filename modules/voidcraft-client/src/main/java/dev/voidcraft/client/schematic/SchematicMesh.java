package dev.voidcraft.client.schematic;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The outer skin of a ship's blocks, for the whole-ship systems display's 3D schematic.
 *
 * <p>Only faces with no block on their far side are kept: a solid hull shows its skin and its
 * interior surfaces — the walls of its rooms — and none of the faces buried between two plates. That
 * is what lets the display draw the hull translucent, as a lit schematic with the rooms and the
 * systems inside visible through it, rather than as a solid block.
 *
 * <p><b>The face count is bounded, not merely the extent.</b> A hull's exposed surface can reach six
 * faces a block — a checkerboard of 64 cubed is three quarters of a million — so {@link #build}
 * never returns more than it is allowed: when the blocks' own faces exceed the budget, it draws the
 * hull from coarser cells, two blocks a side, then four, and so on, until the skin fits. A large ship
 * loses its interior walls on the display before it costs the frame anything more; the degradation
 * is reported ({@link Hull#cellSize()}) rather than hidden.
 */
public final class SchematicMesh {

    /** The most faces a hull is drawn with; above this it is drawn from coarser cells. */
    public static final int MAX_FACES = 24_576;

    /** The coarsest cell a hull is ever drawn from, in blocks a side. */
    public static final int MAX_CELL_SIZE = 64;

    private static final BlockFacing[] SIDES = BlockFacing.values();

    private SchematicMesh() {
    }

    /**
     * A hull's skin as flat arrays, ready to project every frame without allocating.
     *
     * @param faces how many faces there are
     * @param corners four corners a face, three coordinates a corner, relative to the extent's minimum
     *     corner so a shipyard position millions of blocks out keeps its precision
     * @param families each face's family ordinal
     * @param sides each face's {@link BlockFacing} ordinal
     * @param cellSize the edge of the cells the skin was built from: 1 when every block has its own
     *     faces, larger when the hull had to be coarsened to fit the budget
     */
    public record Hull(int faces, float[] corners, byte[] families, byte[] sides, int cellSize) {

        public Hull {
            Objects.requireNonNull(corners, "corners");
            Objects.requireNonNull(families, "families");
            Objects.requireNonNull(sides, "sides");
            if (corners.length != faces * 12 || families.length != faces || sides.length != faces) {
                throw new IllegalArgumentException("arrays do not match " + faces + " faces");
            }
        }
    }

    /**
     * The skin of a grid of blocks, at the finest cell size whose skin fits the budget.
     *
     * @param voxels the ship's blocks
     * @param maxFaces the most faces the result may hold, positive
     * @return the skin; a hull too intricate even at {@link #MAX_CELL_SIZE} is returned empty
     */
    public static Hull build(SchematicVoxels voxels, int maxFaces) {
        Objects.requireNonNull(voxels, "voxels");
        if (maxFaces <= 0) {
            throw new IllegalArgumentException("maxFaces must be positive");
        }
        for (int size = 1; size <= MAX_CELL_SIZE; size *= 2) {
            Coarse grid = Coarse.of(voxels, size);
            int count = grid.exposedCount(maxFaces);
            if (count <= maxFaces) {
                return grid.hull(count, size);
            }
        }
        return new Hull(0, new float[0], new byte[0], new byte[0], MAX_CELL_SIZE);
    }

    /** A grid of cells {@code size} blocks a side, each holding the most telling family inside it. */
    private record Coarse(int sizeX, int sizeY, int sizeZ, byte[] cells) {

        static Coarse of(SchematicVoxels voxels, int size) {
            int sx = (voxels.sizeX() + size - 1) / size;
            int sy = (voxels.sizeY() + size - 1) / size;
            int sz = (voxels.sizeZ() + size - 1) / size;
            byte[] cells = new byte[sx * sy * sz];
            for (int x = 0; x < voxels.sizeX(); x++) {
                for (int y = 0; y < voxels.sizeY(); y++) {
                    for (int z = 0; z < voxels.sizeZ(); z++) {
                        SchematicPalette.Family family = voxels.familyAt(x, y, z);
                        if (family == null) {
                            continue;
                        }
                        int index = ((x / size) * sy + y / size) * sz + z / size;
                        // A system block outranks plain hull: a coarse cell holding a reactor glows
                        // as the reactor, so coarsening never hides where a system is.
                        if (cells[index] == 0 || family != SchematicPalette.Family.HULL) {
                            cells[index] = (byte) (family.ordinal() + 1);
                        }
                    }
                }
            }
            return new Coarse(sx, sy, sz, cells);
        }

        boolean occupied(int x, int y, int z) {
            return x >= 0 && y >= 0 && z >= 0 && x < sizeX && y < sizeY && z < sizeZ
                    && cells[(x * sizeY + y) * sizeZ + z] != 0;
        }

        /** Counts exposed faces, stopping early once the count is past {@code limit}. */
        int exposedCount(int limit) {
            int count = 0;
            for (int x = 0; x < sizeX; x++) {
                for (int y = 0; y < sizeY; y++) {
                    for (int z = 0; z < sizeZ; z++) {
                        if (cells[(x * sizeY + y) * sizeZ + z] == 0) {
                            continue;
                        }
                        for (BlockFacing side : SIDES) {
                            if (!occupied(x + side.stepX(), y + side.stepY(), z + side.stepZ())) {
                                count++;
                            }
                        }
                        if (count > limit) {
                            return count;
                        }
                    }
                }
            }
            return count;
        }

        Hull hull(int count, int size) {
            float[] corners = new float[count * 12];
            byte[] families = new byte[count];
            byte[] sides = new byte[count];
            int face = 0;
            for (int x = 0; x < sizeX; x++) {
                for (int y = 0; y < sizeY; y++) {
                    for (int z = 0; z < sizeZ; z++) {
                        byte value = cells[(x * sizeY + y) * sizeZ + z];
                        if (value == 0) {
                            continue;
                        }
                        for (BlockFacing side : SIDES) {
                            if (occupied(x + side.stepX(), y + side.stepY(), z + side.stepZ())) {
                                continue;
                            }
                            writeCorners(corners, face * 12, x * size, y * size, z * size, size, side);
                            families[face] = (byte) (value - 1);
                            sides[face] = (byte) side.ordinal();
                            face++;
                        }
                    }
                }
            }
            return new Hull(count, corners, families, sides, size);
        }
    }

    /** Writes a face's four corners, going round it, in the order {@link Face#corners()} gives them. */
    private static void writeCorners(float[] out, int at, float x, float y, float z, float s, BlockFacing side) {
        float x1 = x + s;
        float y1 = y + s;
        float z1 = z + s;
        switch (side) {
            case UP -> quad(out, at, x, y1, z, x1, y1, z, x1, y1, z1, x, y1, z1);
            case DOWN -> quad(out, at, x, y, z, x, y, z1, x1, y, z1, x1, y, z);
            case NORTH -> quad(out, at, x, y, z, x1, y, z, x1, y1, z, x, y1, z);
            case SOUTH -> quad(out, at, x, y, z1, x, y1, z1, x1, y1, z1, x1, y, z1);
            case WEST -> quad(out, at, x, y, z, x, y1, z, x, y1, z1, x, y, z1);
            case EAST -> quad(out, at, x1, y, z, x1, y, z1, x1, y1, z1, x1, y1, z);
            default -> throw new IllegalStateException("no such side " + side);
        }
    }

    private static void quad(float[] out, int at, float ax, float ay, float az, float bx, float by, float bz, float cx,
            float cy, float cz, float dx, float dy, float dz) {
        out[at] = ax;
        out[at + 1] = ay;
        out[at + 2] = az;
        out[at + 3] = bx;
        out[at + 4] = by;
        out[at + 5] = bz;
        out[at + 6] = cx;
        out[at + 7] = cy;
        out[at + 8] = cz;
        out[at + 9] = dx;
        out[at + 10] = dy;
        out[at + 11] = dz;
    }

    /**
     * One visible face of one block.
     *
     * @param cell the block, ship-local
     * @param side which of its faces
     */
    public record Face(BlockCell cell, BlockFacing side) {

        public Face {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(side, "side");
        }

        /** @return the face's four corners, ship-local, going round it */
        public double[][] corners() {
            double x = cell.x();
            double y = cell.y();
            double z = cell.z();
            return switch (side) {
                case UP -> new double[][] {
                    {x, y + 1, z}, {x + 1, y + 1, z}, {x + 1, y + 1, z + 1}, {x, y + 1, z + 1}};
                case DOWN -> new double[][] {{x, y, z}, {x, y, z + 1}, {x + 1, y, z + 1}, {x + 1, y, z}};
                case NORTH -> new double[][] {{x, y, z}, {x + 1, y, z}, {x + 1, y + 1, z}, {x, y + 1, z}};
                case SOUTH -> new double[][] {
                    {x, y, z + 1}, {x, y + 1, z + 1}, {x + 1, y + 1, z + 1}, {x + 1, y, z + 1}};
                case WEST -> new double[][] {{x, y, z}, {x, y + 1, z}, {x, y + 1, z + 1}, {x, y, z + 1}};
                case EAST -> new double[][] {
                    {x + 1, y, z}, {x + 1, y, z + 1}, {x + 1, y + 1, z + 1}, {x + 1, y + 1, z}};
            };
        }
    }

    /**
     * The faces of a set of occupied cells that are not against another occupied cell.
     *
     * @param occupied the ship's block cells
     * @return every exposed face, in no particular order
     */
    public static List<Face> exposedFaces(Set<BlockCell> occupied) {
        Objects.requireNonNull(occupied, "occupied");
        List<Face> faces = new ArrayList<>();
        for (BlockCell cell : occupied) {
            for (BlockFacing side : BlockFacing.values()) {
                BlockCell beyond = new BlockCell(
                        cell.x() + side.stepX(), cell.y() + side.stepY(), cell.z() + side.stepZ());
                if (!occupied.contains(beyond)) {
                    faces.add(new Face(cell, side));
                }
            }
        }
        return faces;
    }
}
