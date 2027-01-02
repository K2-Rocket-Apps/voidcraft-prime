package dev.voidcraft.engine.ground;

/** What a whole section of 16 x 16 x 16 cells says of its fluid, so that most sections need no look at their cells. */
public enum GroundWater {
    /** No cell holds a fluid. */
    NONE,
    /** Every cell is full of the same fluid. */
    ALL,
    /** The cells have to be asked one by one. */
    SOME
}
