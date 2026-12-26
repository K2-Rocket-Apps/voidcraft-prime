package dev.voidcraft.model.block;

import java.util.List;
import java.util.Objects;

/**
 * What gets into an empty cell by itself and leaves it as open as it was: water, lava and fire.
 *
 * <p>Nobody builds with these. They run or spread into a hole in a hull, so a system that asks "is this cell still
 * empty?" and means "is there still a hole here?" must not take them for a block. It asks {@link #isOpen} instead of
 * comparing with {@link BlockTypeId#AIR}.
 *
 * <p>Known by type, because a {@link BlockSample} says no more than that. A fluid added by another mod is not on the
 * list and still counts as a block.
 */
public final class OpenCells {

    /** The blocks that stand in an open cell without filling it. Air is not one of them: it is no block at all. */
    public static final List<BlockTypeId> FILLINGS = List.of(
            new BlockTypeId("minecraft", "water"),
            new BlockTypeId("minecraft", "lava"),
            new BlockTypeId("minecraft", "bubble_column"),
            new BlockTypeId("minecraft", "fire"),
            new BlockTypeId("minecraft", "soul_fire"));

    private OpenCells() {
    }

    /**
     * Whether a cell holding this is still open.
     *
     * @param standing what the cell holds
     * @return true for air and for every one of {@link #FILLINGS}
     */
    public static boolean isOpen(BlockTypeId standing) {
        return Objects.requireNonNull(standing, "standing").equals(BlockTypeId.AIR) || FILLINGS.contains(standing);
    }

    /**
     * Whether a sampled cell holds a block of the ship's: what a shot, a beam or a blast can meet. A sample's own
     * {@link BlockSample#solid()} is true of water and fire too: a live ship answers it for all that is not air.
     *
     * @param sample what the cell holds
     * @return true for a block; false for air and for every one of {@link #FILLINGS}
     */
    public static boolean holdsBlock(BlockSample sample) {
        return sample.solid() && !isOpen(sample.type());
    }
}
