package dev.voidcraft.model.block;

/**
 * Why a ship's structure changed.
 *
 * <p>The distinction that matters to a subscriber is not what caused the change in gameplay terms —
 * that is the causal journal's job — but whether cells appeared, disappeared, or were replaced,
 * because a compartment seal, a conduit run, and a component index each care about a different one
 * of those.
 */
public enum StructureChangeKind {

    /** Cells that were empty now hold blocks. */
    BLOCKS_ADDED,

    /** Cells that held blocks are now empty. */
    BLOCKS_REMOVED,

    /** Cells that held blocks now hold different ones. */
    BLOCKS_REPLACED,

    /** More than one of the above in the same committed plan. */
    BLOCKS_MIXED
}
