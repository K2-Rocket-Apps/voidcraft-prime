package dev.voidcraft.model.power;

/**
 * The link-rating scale, and the line between a metered and an unmetered link.
 *
 * <p>ADR-0012 D6 allocates against declared capacities rather than solving a flow, and that
 * remains true of ordinary installed infrastructure: a standard conduit's rating describes what
 * the link is, not a throttle the solver enforces. Issue #33 needs the opposite of that for one
 * specific link — an emergency cable must actually carry less than the conduit it stands in for —
 * so a link rated <em>below</em> the standard installed rating is <b>metered</b>, and a metered
 * link that is also a cut link is enforced exactly by {@link PowerAllocator}.
 *
 * <p>Drawing the line at the standard rating is what keeps the decomposition bounded: the work is
 * proportional to the number of deliberately under-rated links a ship carries — today only
 * emergency cables, whose count is already capped per ship and per server — and not to the size
 * of the graph.
 */
public final class PowerRating {

    /** The rating a normal installed power block links at, in abstract throughput units. */
    public static final int STANDARD_LINK_CAPACITY = 16;

    private PowerRating() {
    }

    /**
     * Whether a link rating is enforced as a throughput limit.
     *
     * @param capacity the edge's rating
     * @return true for a conducting link deliberately rated below standard installation
     */
    public static boolean metered(int capacity) {
        return capacity > 0 && capacity < STANDARD_LINK_CAPACITY;
    }
}
