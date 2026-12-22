package dev.voidcraft.client.warp;

/**
 * Turns a point of the screen into a direction in the bore (Issue #43, Boreshot): right, up and ahead as the crew
 * facing her bow have them. That is the frame the sky's shader thinks in.
 *
 * <p>It takes the picture's own matrix, so the sky turns with everything the game does to the view: the look, the view
 * bob, a hurt tilt, nausea, a zoom, and the warp's own shake. Only directions are read from it; how far the eye has
 * moved does not matter to a sky. One instance is used again for every picture. It names no Minecraft type.
 */
public final class BoreView {

    private final double[] axes = new double[9];
    private final double[] inverse = new double[9];

    /**
     * Column by column: the bore's direction at a screen point is this times {@code (x, y, 1)}, with x and y from -1
     * to 1, right and up.
     */
    public final float[] rays = new float[9];
    /** The size of one pixel at the middle of the picture, radians. */
    public float pixel;

    /**
     * Points the bore along her own axes.
     *
     * @param bow her bow in the world, x, y, z, any length
     * @param top her upward side in the world, any length
     * @return whether the two make a frame; when not, what was set before stands
     */
    public boolean along(double bowX, double bowY, double bowZ, double topX, double topY, double topZ) {
        return false;
    }

    /**
     * Reads one picture's view.
     *
     * @param clip the matrix from a world direction to clip space, column by column, 16 numbers
     * @param height the picture's height, pixels
     * @return whether the view can be used; a picture whose projection is not finite or has no inverse cannot
     */
    public boolean look(float[] clip, int height) {
        return false;
    }
}
