package dev.voidcraft.engine.ground;

/** What the ground source knows of one cell. */
public enum GroundState {
    /** There is no solid ground. */
    EMPTY,
    /** Solid ground that may break. */
    BREAKABLE,
    /** Solid ground that may not break. */
    RIGID,
    /** Not read yet. It is neither solid nor empty: a body whose next step would touch it does not take that step. */
    UNKNOWN
}
