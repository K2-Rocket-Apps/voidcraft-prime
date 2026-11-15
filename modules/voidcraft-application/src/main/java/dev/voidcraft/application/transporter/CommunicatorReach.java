package dev.voidcraft.application.transporter;

import dev.voidcraft.model.space.WorldPoint;

/**
 * How far a player's eye may be from a transporter core when pairing.
 *
 * <p>The core's stored cell is in shipyard space, tens of millions of blocks from the player. Comparing those raw
 * coordinates with the player's position would refuse every real click. The caller converts the cell centre through
 * the ship's frame first. The distance is then from the eye to the nearest point of that one-metre cube, compared
 * with Minecraft 1.20.1's pick range: 4.5 in survival and adventure, 5.0 in creative. A corner of a full cube is
 * about 0.866 from the centre, so a range measured only to the centre, even with half a block added, refuses a
 * click the client still sends.
 */
public final class CommunicatorReach {

    /** Survival and adventure pick range, in metres, to the block. */
    public static final double SURVIVAL_REACH_METRES = 4.5;

    /** Creative pick range, in metres, to the block. */
    public static final double CREATIVE_REACH_METRES = 5.0;

    /** Half the width of one block. The core occupies the cube of this radius about its centre. */
    public static final double HALF_BLOCK_METRES = 0.5;

    private CommunicatorReach() {
    }

    /**
     * @param creative whether the player is in creative mode
     * @return how far the eye may be from the core's cube
     */
    public static double allowedMetres(boolean creative) {
        return creative ? CREATIVE_REACH_METRES : SURVIVAL_REACH_METRES;
    }

    /**
     * @param eye the player's eye, in world metres
     * @param coreCentre the core cell's centre, already transformed into world metres
     * @param allowedMetres {@link #allowedMetres(boolean)}
     * @return whether the eye is within reach of the core's cube
     */
    public static boolean within(WorldPoint eye, WorldPoint coreCentre, double allowedMetres) {
        if (!Double.isFinite(allowedMetres) || allowedMetres < 0.0) {
            return false;
        }
        double dx = beyondCube(eye.x(), coreCentre.x());
        double dy = beyondCube(eye.y(), coreCentre.y());
        double dz = beyondCube(eye.z(), coreCentre.z());
        return dx * dx + dy * dy + dz * dz <= allowedMetres * allowedMetres;
    }

    /** How far a coordinate sits outside the cube face, or zero when it is inside. */
    private static double beyondCube(double eye, double centre) {
        double outside = Math.abs(eye - centre) - HALF_BLOCK_METRES;
        return outside > 0.0 ? outside : 0.0;
    }
}
