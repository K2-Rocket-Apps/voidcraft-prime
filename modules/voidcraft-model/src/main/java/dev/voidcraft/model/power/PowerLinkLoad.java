package dev.voidcraft.model.power;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * What one rated cut link was asked to carry, and what it actually carried, in one tick.
 *
 * <p>{@link #requiredWatts()} is the import the far side needs to serve all of its demand, which
 * is determined by the segment tree rather than chosen by the solver; {@link #flowWatts()} is
 * what the link delivered, never more than its rating. A link whose requirement exceeds its
 * rating is {@link #overloaded()}: the physical risk a temporary cable carries, derived from a
 * committed allocation rather than announced ahead of it.
 *
 * <p>Both endpoint cells are carried so a consumer can recognise its own link without reading the
 * power graph.
 *
 * @param link the published edge
 * @param a cell of the endpoint in the first segment
 * @param b cell of the endpoint in the second segment
 * @param capacity the link's rating in watts
 * @param flowWatts watts delivered across it this tick, at most {@code capacity}
 * @param requiredWatts watts the importing side needed across it to serve all its demand
 */
public record PowerLinkLoad(
        PowerEdgeId link,
        BlockCell a,
        BlockCell b,
        int capacity,
        int flowWatts,
        int requiredWatts) {

    public PowerLinkLoad {
        Objects.requireNonNull(link, "link");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (capacity <= 0) {
            throw new IllegalArgumentException("a rated link must carry something");
        }
        if (flowWatts < 0 || requiredWatts < 0) {
            throw new IllegalArgumentException("link load terms must not be negative");
        }
        if (flowWatts > capacity) {
            throw new IllegalArgumentException(
                    "link " + link + " carried " + flowWatts + " over a rating of " + capacity);
        }
    }

    /** Whether more was needed across this link than its rating allows. */
    public boolean overloaded() {
        return requiredWatts > capacity;
    }

    /** Watts of demand this link's rating refused, zero when it kept up. */
    public int throttledWatts() {
        return Math.max(0, requiredWatts - capacity);
    }

    /** Whether the link is carrying its full rating. */
    public boolean saturated() {
        return flowWatts >= capacity;
    }

    /**
     * Whether one of this link's endpoints is the given cell.
     *
     * @param cell the cell to test
     * @return true when the cell is either endpoint
     */
    public boolean touches(BlockCell cell) {
        Objects.requireNonNull(cell, "cell");
        return a.equals(cell) || b.equals(cell);
    }
}
