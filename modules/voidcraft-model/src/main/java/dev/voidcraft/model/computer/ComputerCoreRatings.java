package dev.voidcraft.model.computer;

/**
 * What a ship computer core draws and how many of a ship's cores one question looks at (ADR-0136 D2).
 *
 * <p>Held in the model so the simulation and the block's tooltip quote the same numbers. The draw sits with the
 * other continuous instruments: a hull camera takes 4 W, a search array and a gravity generator 10 W. The core is the
 * ship's computer only; what Lumen thinks with runs on the player's own machine, so nothing here scales with how
 * clever a model is.
 */
public final class ComputerCoreRatings {

    /** What one core draws, continuously, in watts. */
    public static final int POWER_DRAW_WATTS = 8;

    /** The most cores one availability question looks at; a ship with more is answered by the first ones. */
    public static final int MAX_CORES_CONSIDERED = 64;

    private ComputerCoreRatings() {
    }
}
