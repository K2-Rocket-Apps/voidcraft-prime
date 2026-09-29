package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Random;

/** Synthetic hulls for the hologram's tests, built a section at a time as a scan would. */
final class HullFixtures {

    /** A hull's blocks as a function of the cell, ship-local: 0 for nothing, else a family's code. */
    @FunctionalInterface
    interface Shape {
        int code(int x, int y, int z);
    }

    private HullFixtures() {
    }

    static final int HULL = SchematicPalette.Family.HULL.ordinal() + 1;
    static final int POWER = SchematicPalette.Family.POWER.ordinal() + 1;
    static final int WEAPONS = SchematicPalette.Family.WEAPONS.ordinal() + 1;

    /**
     * A store filled from a shape, section by section.
     *
     * @param extent the extent
     * @param shape the blocks
     * @return the store, frozen
     */
    static HullVoxels voxels(BlockRegion extent, Shape shape) {
        HullVoxels voxels = new HullVoxels(extent);
        fill(voxels, shape);
        voxels.freeze();
        return voxels;
    }

    static void fill(HullVoxels voxels, Shape shape) {
        byte[] codes = new byte[HullVoxels.SECTION_CELLS];
        for (int section = 0; section < voxels.sectionCount(); section++) {
            int wsx = voxels.worldSectionX(section);
            int wsy = voxels.worldSectionY(section);
            int wsz = voxels.worldSectionZ(section);
            boolean any = false;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int code = shape.code(wsx * 16 + x, wsy * 16 + y, wsz * 16 + z);
                        codes[HullVoxels.localIndex(x, y, z)] = (byte) code;
                        any |= code != 0;
                    }
                }
            }
            if (any) {
                voxels.putSection(wsx, wsy, wsz, codes);
            }
        }
    }

    /**
     * A reader over a shape, as the client's blocks would be read.
     *
     * @param shape the blocks
     * @param facing the facing code (a {@link dev.voidcraft.model.space.BlockFacing} ordinal plus one) of a
     *     cell with a facing, 0 for none
     * @return the reader
     */
    static HullScan.SectionReader reader(Shape shape, Shape facing) {
        return (sx, sy, sz, codes, facings) -> {
            boolean any = false;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int i = HullVoxels.localIndex(x, y, z);
                        int code = shape.code(sx * 16 + x, sy * 16 + y, sz * 16 + z);
                        codes[i] = (byte) code;
                        facings[i] = (byte) facing.code(sx * 16 + x, sy * 16 + y, sz * 16 + z);
                        any |= code != 0;
                    }
                }
            }
            return any;
        };
    }

    /** A region from two corners. */
    static BlockRegion box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return BlockRegion.between(new BlockCell(x0, y0, z0), new BlockCell(x1, y1, z1));
    }

    /**
     * A random hull: a blob of mixed families with rooms in it, reproducible from its seed.
     *
     * @param seed the seed
     * @param fill how much of the extent is filled, 0 to 1
     * @return the shape
     */
    static Shape random(long seed, double fill) {
        Random random = new Random(seed);
        long salt = random.nextLong();
        return (x, y, z) -> {
            long h = salt ^ (x * 73_856_093L) ^ (y * 19_349_663L) ^ (z * 83_492_791L);
            h ^= h >>> 29;
            h *= 0x9E3779B97F4A7C15L;
            h ^= h >>> 32;
            double u = (h & 0xFFFFFF) / (double) 0x1000000;
            if (u > fill) {
                return 0;
            }
            int family = (int) ((h >>> 24) & 0xFF);
            return family < 200 ? HULL : 1 + family % SchematicPalette.Family.values().length;
        };
    }

    /**
     * A Cosco-sized decked hull: an ellipsoid 266 wide, 156 tall and 523 long, one plate thick, with a
     * deck every twelve blocks inside and a system block every so often on the decks — about a million
     * blocks, over the Cosco's own extent.
     *
     * @return the extent and the shape
     */
    static BlockRegion coscoExtent() {
        return box(-133, 1, -172, 132, 156, 350);
    }

    static Shape coscoLike() {
        Ellipsoid hull = new Ellipsoid(-0.5, 78.5, 89.0, 133.0, 77.5, 261.5);
        return (x, y, z) -> {
            if (!hull.inside(x, y, z)) {
                return 0;
            }
            // One plate thick: a cell inside with a neighbour outside.
            if (!hull.inside(x + 1, y, z) || !hull.inside(x - 1, y, z) || !hull.inside(x, y + 1, z)
                    || !hull.inside(x, y - 1, z) || !hull.inside(x, y, z + 1) || !hull.inside(x, y, z - 1)) {
                return HULL;
            }
            if (Math.floorMod(y, 12) == 0) {
                if (Math.floorMod(x * 31 + z * 17, 97) == 0) {
                    return POWER;
                }
                return HULL;
            }
            return 0;
        };
    }

    private record Ellipsoid(double cx, double cy, double cz, double rx, double ry, double rz) {

        boolean inside(int x, int y, int z) {
            double dx = (x + 0.5 - cx) / rx;
            double dy = (y + 0.5 - cy) / ry;
            double dz = (z + 0.5 - cz) / rz;
            return dx * dx + dy * dy + dz * dz <= 1.0;
        }
    }
}
