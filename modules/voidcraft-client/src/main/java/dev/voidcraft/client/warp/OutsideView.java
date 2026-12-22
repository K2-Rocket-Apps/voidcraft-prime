package dev.voidcraft.client.warp;

import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;

/**
 * How a picture of a ship going to warp lies in one view of the world (Issue #43, Boreshot): the eye and the way to the
 * screen in that ship's own frame, which is the one the shaders think in.
 *
 * <p>Large ships put their door kilometres ahead, past what the game draws at all. What lies past half that distance is
 * drawn nearer than it is, in its true order and at its true place on the screen, so nothing is cut off. One instance is
 * used again for every picture. It names no Minecraft type.
 */
public final class OutsideView {

    /** How far off a block of the cage may be before the coarse cage does: the pixels it is wide. */
    private static final double FINE_PIXELS = 3;

    /** {@code uEye}: the eye in the ship's frame. */
    public final float[] eye = new float[3];
    /** {@code uRowX}, {@code uRowY}, {@code uRowW}: from a point less the eye to the screen. */
    public final float[] rowX = new float[4];
    public final float[] rowY = new float[4];
    public final float[] rowW = new float[4];
    /**
     * {@code uDepth}: a distance {@code w} has the depth {@code [0] + [1] / w}; past {@code [2]} it is drawn nearer, and
     * never as far as {@code [3]}.
     */
    public final float[] depth = new float[4];
    /** {@code uRight} and {@code uUp}: the screen's own axes in the ship's frame. */
    public final float[] right = new float[3];
    public final float[] up = new float[3];
    /** {@code uSunD}: toward the star, in the ship's frame. */
    public final float[] sun = new float[3];
    /** {@code uPixW}: how large a pixel is at a distance of 1. */
    public float pixel;

    private final double[] axes = new double[9];
    private double scale;

    /**
     * Reads one view.
     *
     * @param frame the picture
     * @param clip the matrix from a world point less the camera to clip space, column by column, 16 numbers
     * @param cameraX the camera in the world
     * @param cameraY the same
     * @param cameraZ the same
     * @param height the picture's height, pixels
     * @return whether it can be drawn; a view whose projection is not one an eye has cannot
     */
    public boolean look(Frame frame, float[] clip, double cameraX, double cameraY, double cameraZ, int height) {
        return false;

    }

    private static double square(double x) {
        return x * x;
    }

    /** Points {@link #sun} along a world direction. */
    public void light(double x, double y, double z) {

    }

    /**
     * @param distance how far off something is, metres
     * @return how far off it is drawn: the same up to half of what the game draws, and always less than all of it
     */
    public double shown(double distance) {
        return distance;

    }

    /**
     * Whether any block of the cage can be on the screen. The door's light is seen from much further round, so this is
     * for the blocks alone.
     *
     * @param frame the picture this looked at last
     * @return false when none can be
     */
    public boolean cageInView(Frame frame) {
        return true;

    }

    /**
     * @param frame the picture this looked at last
     * @return whether its blocks are large enough on the screen to be worth all of them
     */
    public boolean fine(Frame frame) {
        return true;

    }

    /**
     * Where a point of the ship's frame is drawn, for whoever draws without the shaders.
     *
     * @param x the point
     * @param y the same
     * @param z the same
     * @param out metres from the camera along the world's axes
     */
    void place(double x, double y, double z, double[] out) {

    }
}
