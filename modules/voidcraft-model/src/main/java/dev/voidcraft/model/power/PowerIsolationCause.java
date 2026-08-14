package dev.voidcraft.model.power;

/**
 * Why a node is absent from a published conducting network.
 *
 * <p>This is topology provenance for Issue #16, not allocated-flow provenance. A solver degrades
 * when the cause is {@link #OWNERSHIP_INVALID} or {@link #UNPUBLISHED}.
 */
public enum PowerIsolationCause {

    /** The node is damaged and does not conduct. */
    DAMAGED_NODE,

    /** Every incident edge is switched off. */
    OPEN_BREAKER,

    /** Every incident edge has zero capacity. */
    ZERO_CAPACITY,

    /** Every incident edge is damaged. */
    DAMAGED_EDGE,

    /** Ship ownership is unassigned; the view is not solvable. */
    OWNERSHIP_INVALID,

    /** The published view is dirty, empty, or has not assigned this conducting node yet. */
    UNPUBLISHED
}
