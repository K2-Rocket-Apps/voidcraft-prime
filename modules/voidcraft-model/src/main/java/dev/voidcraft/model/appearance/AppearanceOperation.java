package dev.voidcraft.model.appearance;

/** What an appearance request does to the blocks it selects. */
public enum AppearanceOperation {
    /** Each selected block is drawn as the chosen appearance; the block itself is not touched. */
    APPLY,
    /** Each selected block is drawn as itself again. */
    RESTORE
}
