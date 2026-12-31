package dev.voidcraft.contract.warp;

/**
 * Render-only offsets of one hull. Both the ship renderer and the far hull sample the same motion.
 * A sample never changes the tick transform or the collision body.
 */
public interface WarpRenderMotion {
    /** Distance between frames that distinguishes a teleport from flight, in metres. */
    double JUMP_METRES = 2_000;

    /**
     * @param nanos the frame's clock
     * @return {port, up, bow, stretch, shown, roll} in model metres, bow scale, visibility and radians; with two more,
     *     how far her bow is swung toward her model {@code x} and up; with three more, her middle in her model, which
     *     she is then turned about; or null when the motion is over
     */
    double[] at(long nanos);

    /** @return whether to keep drawing the hull at its departure point through a jump */
    boolean holdsThroughJump();

    /**
     * @param offsets a live motion sample
     * @return whether this frame draws the hull (older samples omit the visibility channel)
     */
    static boolean shown(double[] offsets) {
        return offsets.length <= 4 || offsets[4] > 0.5;
    }
}
