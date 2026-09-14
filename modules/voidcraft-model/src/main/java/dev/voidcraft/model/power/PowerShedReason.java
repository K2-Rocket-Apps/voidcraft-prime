package dev.voidcraft.model.power;

/**
 * Why a consumer received less than its demanded watts this tick.
 *
 * <p>This is allocated-flow provenance, distinct from {@link PowerIsolationCause} which is
 * topology provenance. A fully served consumer has {@link #NONE}.
 *
 * <p><b>Declaration order is severity order</b>, and at least one consumer compares these by
 * ordinal to report the worst reason among a group of loads. A new constant belongs at its
 * severity, not appended: reached-but-throttled is worse than outbid for watts and better than
 * unreachable. Nothing persists or transmits the ordinal, so the ladder can stay honest.
 */
public enum PowerShedReason {

    /** The consumer received its full demanded watts. */
    NONE,

    /** Supply ran out after higher-priority loads were served. */
    PRIORITY,

    /**
     * Supply exists and conducts, but every route to it crosses a rated cut link that is already
     * carrying its full rating. An emergency cable's whole point is to produce this.
     */
    LINK_LIMITED,

    /** The consumer is not in a conducting published network. */
    ISOLATED,

    /** The published view was not solvable, so every load was refused. */
    DEGRADED
}
