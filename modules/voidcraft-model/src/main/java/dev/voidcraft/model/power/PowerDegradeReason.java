package dev.voidcraft.model.power;

/**
 * Why a P5 solver refused to allocate against a published view.
 *
 * <p>A solvable view has {@link #NONE}. Any other value means storage is frozen, generation is
 * zero, and every load is isolated rather than invented.
 */
public enum PowerDegradeReason {

    /** The view is ownership-valid and not dirty; allocation may run. */
    NONE,

    /** Split/merge ownership is unassigned; ADR-0012 D6 forbids a solve. */
    OWNERSHIP_INVALID,

    /** The live graph is ahead of the published view; ADR-0012 D6 forbids a solve. */
    DIRTY
}
