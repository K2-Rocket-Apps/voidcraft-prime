package dev.voidcraft.model.power;

/**
 * Why a consumer received less than its demanded watts this tick.
 *
 * <p>This is allocated-flow provenance, distinct from {@link PowerIsolationCause} which is
 * topology provenance. A fully served consumer has {@link #NONE}.
 */
public enum PowerShedReason {

    /** The consumer received its full demanded watts. */
    NONE,

    /** Supply ran out after higher-priority loads were served. */
    PRIORITY,

    /** The consumer is not in a conducting published network. */
    ISOLATED,

    /** The published view was not solvable, so every load was refused. */
    DEGRADED
}
