package dev.voidcraft.engine.body;

/** Why a body did not take a step that others took. */
public enum HeldReason {
    /** It was not held. */
    NONE,
    /** Its next step would touch ground that has not been read yet. It keeps its place and its speed. */
    GROUND_UNKNOWN,
    /** The work of its crash did not fit in this tick, so the crash runs in slow motion. */
    WORK_LIMIT
}
