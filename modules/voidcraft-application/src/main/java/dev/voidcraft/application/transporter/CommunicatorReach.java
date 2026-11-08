package dev.voidcraft.application.transporter;

import dev.voidcraft.model.space.WorldPoint;

/**
 * How far a player's eye may be from a transporter core's world position when pairing.
 *
 * <p>The core's stored cell is in shipyard space, tens of millions of blocks from the player. Comparing those raw
 * coordinates with the player's position would refuse every real click and would also accept nothing useful about a
 * forged one. The caller converts the cell through the ship's frame first. The distances here are Minecraft 1.20.1's
 * own pick ranges (4.5 survival, 5 creative) plus half a block, because the player clicks a face and the point checked
 * is the cell centre.
 */
public final class CommunicatorReach {

    /** Survival and adventure pick range, in metres. */
    public static final double SURVIVAL_REACH_METRES = 4.5;

    /** Creative pick range, in metres. */
    public static final double CREATIVE_REACH_METRES = 5.0;

    /** From a clicked face to the cell centre. */
    public static final double FACE_TO_CENTRE_METRES = 0.5;

    private CommunicatorReach() {
    }

    /**
     * @param creative whether the player builds instantly
     * @return how far the eye may be from the cell centre
     */
    public static double allowedMetres(boolean creative) {
        return (creative ? CREATIVE_REACH_METRES : SURVIVAL_REACH_METRES) + FACE_TO_CENTRE_METRES;
    }

    /**
     * @param eye the player's eye, in world metres
     * @param coreWorld the core cell's centre, already transformed into world metres
     * @param allowedMetres {@link #allowedMetres(boolean)}
     * @return whether the eye is close enough
     */
    public static boolean within(WorldPoint eye, WorldPoint coreWorld, double allowedMetres) {
        if (!Double.isFinite(allowedMetres) || allowedMetres < 0.0) {
            return false;
        }
        return coreWorld.minus(eye).length() <= allowedMetres;
    }
}
