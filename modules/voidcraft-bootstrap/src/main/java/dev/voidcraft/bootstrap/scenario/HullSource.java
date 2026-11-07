package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A hull produced a section at a time rather than held whole.
 *
 * <p>A {@link Blueprint} keeps every block in a map, which is right for a ship of a few thousand
 * blocks and wrong for a capital hull of hundreds of thousands: the map alone would be larger than
 * the ship's own chunk storage. A source instead answers "which 16-cube sections hold anything" and
 * "what is in this one", so a build streams it into the world one slab at a time
 * ({@link ScenarioBuild#streamedShip}) and never holds more than one section's blocks. A
 * {@link Blueprint} is itself a source ({@link Blueprint#asSource()}), so the small hulls take the
 * same path unchanged.
 *
 * <p>Coordinates are relative to the hull origin, exactly as a blueprint's are: {@code +Z} is the
 * bow, {@code +X} is port (ADR-0062), {@code +Y} is up, and a block's facing is its front.
 */
public interface HullSource {

    /** The edge of a section, in cells: the same 16 a Minecraft chunk section spans. */
    int SECTION = 16;

    /**
     * Every block the hull places lies inside this box.
     *
     * @return the inclusive bounds, relative to the hull origin
     */
    BlockRegion bounds();

    /**
     * The sections that hold at least one block, in the order a build should commit them.
     *
     * @return the occupied sections
     */
    List<SectionKey> sections();

    /**
     * Writes one section's blocks.
     *
     * <p>Deterministic: the same section always yields the same blocks in the same order, and no
     * cell twice. A section not in {@link #sections()} yields nothing.
     *
     * @param section the section
     * @param sink where each block goes
     */
    void fillSection(SectionKey section, Sink sink);

    /**
     * How many blocks the whole hull places.
     *
     * @return the count
     */
    long blockCount();

    /**
     * The rooms the hull's generator named, by a cell of each room's air relative to the hull's origin (plan section
     * 7.3, step 4).
     *
     * @return the named rooms, none by default
     */
    default java.util.Map<dev.voidcraft.model.space.BlockCell, String> rooms() {
        return java.util.Map.of();
    }

    /** Receives one block of a section. */
    @FunctionalInterface
    interface Sink {

        /**
         * One block.
         *
         * @param x x relative to the hull origin
         * @param y y relative to the hull origin
         * @param z z relative to the hull origin
         * @param type the block
         * @param facing which way it faces, when it has a front
         */
        void place(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing);

        /**
         * One block with the state properties it was put down with (ADR-0144), which a hull copied from a ship
         * carries and a designed one does not. A sink that has no use for properties drops them, and the block is
         * placed in its default state.
         *
         * @param x x relative to the hull origin
         * @param y y relative to the hull origin
         * @param z z relative to the hull origin
         * @param type the block
         * @param facing which way it faces, when it has a front
         * @param properties its other state properties, none for the type's defaults
         */
        default void place(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing,
                BlockProperties properties) {
            place(x, y, z, type, facing);
        }
    }

    /**
     * One 16-cube of hull-relative space: the cells whose coordinates floor-divide by 16 to these.
     *
     * @param x section x
     * @param y section y
     * @param z section z
     */
    record SectionKey(int x, int y, int z) implements Comparable<SectionKey> {

        /**
         * The section a cell lies in.
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return its section
         */
        public static SectionKey containing(int x, int y, int z) {
            return new SectionKey(Math.floorDiv(x, SECTION), Math.floorDiv(y, SECTION), Math.floorDiv(z, SECTION));
        }

        /** @return the lowest cell this section holds, hull-relative */
        public int minX() {
            return x * SECTION;
        }

        /** @return the lowest cell this section holds, hull-relative */
        public int minY() {
            return y * SECTION;
        }

        /** @return the lowest cell this section holds, hull-relative */
        public int minZ() {
            return z * SECTION;
        }

        /**
         * Commit order: bottom up, then along the keel, then across. A hull is written from the
         * keel upward, so what is placed never waits on what is above it.
         */
        @Override
        public int compareTo(SectionKey other) {
            Objects.requireNonNull(other, "other");
            int byY = Integer.compare(y, other.y);
            if (byY != 0) {
                return byY;
            }
            int byZ = Integer.compare(z, other.z);
            return byZ != 0 ? byZ : Integer.compare(x, other.x);
        }
    }
}
