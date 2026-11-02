package dev.voidcraft.model.appearance;

/** Which of the blocks inside a selection a request reaches. */
public enum AppearanceFilter {
    /** Every block in the selection that can be restyled. */
    ANY,
    /** Only blocks of the same type as the anchor block, so a hull's plating changes and her consoles do not. */
    MATCHING_TARGET
}
