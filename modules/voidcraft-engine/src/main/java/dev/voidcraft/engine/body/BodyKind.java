package dev.voidcraft.engine.body;

/** What a body is. The solver treats all three alike, except that a fixed body is never moved. */
public enum BodyKind {
    /** A ship. */
    HULL,
    /** A piece that broke off a ship. */
    WRECK,
    /** A block shape that stands still, such as a lab wall. Natural ground comes from the ground source instead. */
    FIXED
}
