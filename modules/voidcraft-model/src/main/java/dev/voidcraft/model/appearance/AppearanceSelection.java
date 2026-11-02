package dev.voidcraft.model.appearance;

import dev.voidcraft.model.space.BlockCell;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;

/**
 * Which placed blocks an appearance change reaches: an anchor block and how far the selection extends from it
 * along each of the six grid directions, cut to a box or to the ellipsoid inside that box.
 *
 * <p>The coordinates are the level's own block positions, the ones a block is stored at. Aboard a Valkyrien Skies
 * ship that is her shipyard position, which is ship-local and does not move when she flies, so a selection made on
 * a ship stays on the same blocks however far she travels. "Up" is the grid's {@code +Y}, which aboard a ship is her
 * own dorsal side, not the world's up.
 *
 * <p>Every way of choosing an area (a single block, explicit extents, a radius limited to some directions, or two
 * corners) is reduced to the same anchor-plus-extents form, so the client's count and preview and the server's
 * application walk exactly the same cells in exactly the same order.
 *
 * @param anchor the block the selection is measured from
 * @param extents how many blocks the selection reaches past the anchor in each direction
 * @param shape the box, or the ellipsoid inscribed in it
 */
public record AppearanceSelection(BlockCell anchor, Extents extents, Shape shape) {

    /** The furthest a selection may reach from its anchor in any one direction, in blocks. */
    public static final int MAX_EXTENT = 96;

    /**
     * The most cells one selection may cover. The server walks a selection over several ticks within a fixed budget,
     * so this bounds how long a single request can keep it busy and how large a preview the client builds.
     */
    public static final int MAX_VOLUME = 131_072;

    private static final int OFFSET_BIAS = 128;

    /** The selection's outline. */
    public enum Shape {
        /** Every cell of the box. */
        BOX,
        /** The cells inside the ellipsoid that touches the middle of each of the box's faces. */
        ELLIPSOID
    }

    /** One of the six grid directions a selection can extend in. */
    public enum Side {
        /** {@code +Y}: up on the ground, dorsal aboard a ship. */
        UP,
        /** {@code -Y}: down on the ground, ventral aboard a ship. */
        DOWN,
        /** {@code -Z}: north on the ground, the stern aboard a ship. */
        NORTH,
        /** {@code +Z}: south on the ground, the bow aboard a ship. */
        SOUTH,
        /** {@code +X}: east on the ground, port aboard a ship. */
        EAST,
        /** {@code -X}: west on the ground, starboard aboard a ship. */
        WEST
    }

    /**
     * How far a selection reaches past its anchor along each direction.
     *
     * @param up blocks along {@code +Y}
     * @param down blocks along {@code -Y}
     * @param north blocks along {@code -Z}
     * @param south blocks along {@code +Z}
     * @param east blocks along {@code +X}
     * @param west blocks along {@code -X}
     */
    public record Extents(int up, int down, int north, int south, int east, int west) {

        /** The anchor alone. */
        public static final Extents NONE = new Extents(0, 0, 0, 0, 0, 0);

        public Extents {
            check(up, "up");
            check(down, "down");
            check(north, "north");
            check(south, "south");
            check(east, "east");
            check(west, "west");
        }

        private static void check(int value, String name) {
            if (value < 0 || value > MAX_EXTENT) {
                throw new IllegalArgumentException(name + " extent " + value + " is outside 0.." + MAX_EXTENT);
            }
        }

        /**
         * The same radius along every enabled side and nothing along the others.
         *
         * @param radius the reach, 0..{@link #MAX_EXTENT}
         * @param sides the sides the selection extends toward
         * @return the extents
         */
        public static Extents radius(int radius, Set<Side> sides) {
            Objects.requireNonNull(sides, "sides");
            return new Extents(
                    sides.contains(Side.UP) ? radius : 0,
                    sides.contains(Side.DOWN) ? radius : 0,
                    sides.contains(Side.NORTH) ? radius : 0,
                    sides.contains(Side.SOUTH) ? radius : 0,
                    sides.contains(Side.EAST) ? radius : 0,
                    sides.contains(Side.WEST) ? radius : 0);
        }

        /**
         * @param side a direction
         * @return how far the selection reaches that way
         */
        public int toward(Side side) {
            return switch (Objects.requireNonNull(side, "side")) {
                case UP -> up;
                case DOWN -> down;
                case NORTH -> north;
                case SOUTH -> south;
                case EAST -> east;
                case WEST -> west;
            };
        }

        /**
         * @param side a direction
         * @param value its new reach, clamped to 0..{@link #MAX_EXTENT}
         * @return these extents with that one changed
         */
        public Extents with(Side side, int value) {
            int v = Math.max(0, Math.min(MAX_EXTENT, value));
            return switch (Objects.requireNonNull(side, "side")) {
                case UP -> new Extents(v, down, north, south, east, west);
                case DOWN -> new Extents(up, v, north, south, east, west);
                case NORTH -> new Extents(up, down, v, south, east, west);
                case SOUTH -> new Extents(up, down, north, v, east, west);
                case EAST -> new Extents(up, down, north, south, v, west);
                case WEST -> new Extents(up, down, north, south, east, v);
            };
        }
    }

    public AppearanceSelection {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(extents, "extents");
        Objects.requireNonNull(shape, "shape");
    }

    /**
     * @param anchor the one block
     * @return a selection of that block alone
     */
    public static AppearanceSelection single(BlockCell anchor) {
        return new AppearanceSelection(anchor, Extents.NONE, Shape.BOX);
    }

    /**
     * The box with two blocks at opposite corners.
     *
     * @param first one corner, which becomes the anchor
     * @param second the opposite corner
     * @return the selection
     * @throws IllegalArgumentException when the corners are further apart than {@link #MAX_EXTENT} along an axis
     */
    public static AppearanceSelection corners(BlockCell first, BlockCell second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        long dx = (long) second.x() - first.x();
        long dy = (long) second.y() - first.y();
        long dz = (long) second.z() - first.z();
        if (Math.abs(dx) > MAX_EXTENT || Math.abs(dy) > MAX_EXTENT || Math.abs(dz) > MAX_EXTENT) {
            throw new IllegalArgumentException("corners " + first + " and " + second + " are more than "
                    + MAX_EXTENT + " blocks apart along an axis");
        }
        return new AppearanceSelection(first, new Extents(
                (int) Math.max(0, dy), (int) Math.max(0, -dy),
                (int) Math.max(0, -dz), (int) Math.max(0, dz),
                (int) Math.max(0, dx), (int) Math.max(0, -dx)), Shape.BOX);
    }

    /**
     * Whether two corners make a box this class accepts.
     *
     * @param first one corner
     * @param second the other
     * @return true when they are within {@link #MAX_EXTENT} along every axis and the box is not over
     *     {@link #MAX_VOLUME}
     */
    public static boolean cornersFit(BlockCell first, BlockCell second) {
        long dx = Math.abs((long) second.x() - first.x());
        long dy = Math.abs((long) second.y() - first.y());
        long dz = Math.abs((long) second.z() - first.z());
        return dx <= MAX_EXTENT && dy <= MAX_EXTENT && dz <= MAX_EXTENT
                && (dx + 1) * (dy + 1) * (dz + 1) <= MAX_VOLUME;
    }

    /** @return the lowest x the selection reaches */
    public int minX() {
        return anchor.x() - extents.west();
    }

    /** @return the highest x the selection reaches */
    public int maxX() {
        return anchor.x() + extents.east();
    }

    /** @return the lowest y the selection reaches */
    public int minY() {
        return anchor.y() - extents.down();
    }

    /** @return the highest y the selection reaches */
    public int maxY() {
        return anchor.y() + extents.up();
    }

    /** @return the lowest z the selection reaches */
    public int minZ() {
        return anchor.z() - extents.north();
    }

    /** @return the highest z the selection reaches */
    public int maxZ() {
        return anchor.z() + extents.south();
    }

    /** @return the number of cells in the bounding box, whatever the shape */
    public long boxVolume() {
        return (long) (extents.east() + extents.west() + 1)
                * (extents.up() + extents.down() + 1)
                * (extents.north() + extents.south() + 1);
    }

    /** @return whether the bounding box is within {@link #MAX_VOLUME} */
    public boolean withinLimits() {
        return boxVolume() <= MAX_VOLUME;
    }

    /**
     * Whether a cell, given by its offset from the anchor, is in the selection.
     *
     * @param dx offset along x
     * @param dy offset along y
     * @param dz offset along z
     * @return true when the cell is inside the box and, for an ellipsoid, inside the ellipsoid
     */
    public boolean containsOffset(int dx, int dy, int dz) {
        if (dx > extents.east() || -dx > extents.west()
                || dy > extents.up() || -dy > extents.down()
                || dz > extents.south() || -dz > extents.north()) {
            return false;
        }
        if (shape == Shape.BOX) {
            return true;
        }
        double sum = term(dx, dx >= 0 ? extents.east() : extents.west())
                + term(dy, dy >= 0 ? extents.up() : extents.down())
                + term(dz, dz >= 0 ? extents.south() : extents.north());
        return sum <= 1.0;
    }

    /**
     * Whether a cell is in the selection.
     *
     * @param cell the cell
     * @return true when it is
     */
    public boolean contains(BlockCell cell) {
        long dx = (long) cell.x() - anchor.x();
        long dy = (long) cell.y() - anchor.y();
        long dz = (long) cell.z() - anchor.z();
        if (Math.abs(dx) > MAX_EXTENT || Math.abs(dy) > MAX_EXTENT || Math.abs(dz) > MAX_EXTENT) {
            return false;
        }
        return containsOffset((int) dx, (int) dy, (int) dz);
    }

    private static double term(int offset, int extent) {
        if (offset == 0) {
            return 0.0;
        }
        // Half a block of slack rasterises the ellipsoid the way a player expects: a radius-r sphere reaches the
        // r-th block along each axis instead of stopping one short of it.
        double reach = extent + 0.5;
        return (offset * (double) offset) / (reach * reach);
    }

    /**
     * Every cell of the selection as a packed offset from the anchor, nearest first.
     *
     * <p>The order is by squared distance from the anchor, ties broken by the packed offset, so it is the same on
     * every machine. A change that stops after a number of blocks therefore always takes the nearest ones.
     *
     * @return the packed offsets; read each with {@link #offsetX}, {@link #offsetY} and {@link #offsetZ}
     * @throws IllegalStateException when the selection is over {@link #MAX_VOLUME}
     */
    public int[] orderedOffsets() {
        if (!withinLimits()) {
            throw new IllegalStateException("selection of " + boxVolume() + " cells is over " + MAX_VOLUME);
        }
        long[] keyed = new long[(int) boxVolume()];
        int count = 0;
        for (int dy = -extents.down(); dy <= extents.up(); dy++) {
            for (int dz = -extents.north(); dz <= extents.south(); dz++) {
                for (int dx = -extents.west(); dx <= extents.east(); dx++) {
                    if (containsOffset(dx, dy, dz)) {
                        long distance = (long) dx * dx + (long) dy * dy + (long) dz * dz;
                        keyed[count++] = (distance << 32) | (pack(dx, dy, dz) & 0xFFFFFFFFL);
                    }
                }
            }
        }
        Arrays.sort(keyed, 0, count);
        int[] offsets = new int[count];
        for (int i = 0; i < count; i++) {
            offsets[i] = (int) keyed[i];
        }
        return offsets;
    }

    /**
     * Packs an offset of at most {@link #MAX_EXTENT} along each axis into one int.
     *
     * @param dx offset along x
     * @param dy offset along y
     * @param dz offset along z
     * @return the packed offset
     */
    public static int pack(int dx, int dy, int dz) {
        if (Math.abs(dx) > MAX_EXTENT || Math.abs(dy) > MAX_EXTENT || Math.abs(dz) > MAX_EXTENT) {
            throw new IllegalArgumentException("offset (" + dx + ", " + dy + ", " + dz + ") is out of range");
        }
        return ((dy + OFFSET_BIAS) << 16) | ((dz + OFFSET_BIAS) << 8) | (dx + OFFSET_BIAS);
    }

    /**
     * @param packed a packed offset
     * @return its x
     */
    public static int offsetX(int packed) {
        return (packed & 0xFF) - OFFSET_BIAS;
    }

    /**
     * @param packed a packed offset
     * @return its y
     */
    public static int offsetY(int packed) {
        return ((packed >> 16) & 0xFF) - OFFSET_BIAS;
    }

    /**
     * @param packed a packed offset
     * @return its z
     */
    public static int offsetZ(int packed) {
        return ((packed >> 8) & 0xFF) - OFFSET_BIAS;
    }
}
