package dev.voidcraft.model.ship;

/**
 * What a lifecycle state does with asynchronous work, from ADR-0002 Decision D4's state table.
 */
public enum JobPolicy {

    /** No work exists or may be scheduled. */
    NONE,

    /**
     * Only the index build that gates {@code DISCOVERED -> ACTIVE} may run. Declaring a ship
     * indexed the instant it appears would let commands and physics run against derived state that
     * does not exist yet, which is why this is a distinct policy and not simply {@link #SCHEDULED}.
     */
    INDEX_BUILD_ONLY,

    /** Bounded work may be scheduled and published normally. */
    SCHEDULED,

    /** In-flight work is cancelled cooperatively by the lifecycle fence and none is scheduled. */
    CANCELLED
}
