package dev.voidcraft.engine.rule;

/** Whether the blocks of a body may break in a contact. It is told before the step and settled at first touch. */
public enum BreakRule {
    /** Her blocks break. */
    BREAKS,
    /** Her blocks never break. She still stops the other body, and never bounces it. */
    HOLDS,
    /** Her blocks break only if she brought at least a quarter of the closing speed by herself. */
    HOLDS_UNLESS_SHE_DROVE
}
