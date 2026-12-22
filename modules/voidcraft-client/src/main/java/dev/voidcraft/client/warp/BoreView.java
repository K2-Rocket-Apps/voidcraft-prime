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
        double bow = Math.sqrt(bowX * bowX + bowY * bowY + bowZ * bowZ);
        // Right is ahead across up: the game's world is right-handed, so facing +z starboard is -x.
        double x = bowY * topZ - bowZ * topY;
        double y = bowZ * topX - bowX * topZ;
        double z = bowX * topY - bowY * topX;
        double right = Math.sqrt(x * x + y * y + z * z);
        if (!(bow > 1e-9) || !(right > 1e-9 * bow) || !Double.isFinite(bow) || !Double.isFinite(right)) {
            return false;
        }
        axes[0] = x / right;
        axes[1] = y / right;
        axes[2] = z / right;
        axes[6] = bowX / bow;
        axes[7] = bowY / bow;
        axes[8] = bowZ / bow;
        // Up is made square to both: a hull's own axes are square already, a course and a guess at up need not be.
        axes[3] = axes[1] * axes[8] - axes[2] * axes[7];
        axes[4] = axes[2] * axes[6] - axes[0] * axes[8];
        axes[5] = axes[0] * axes[7] - axes[1] * axes[6];
        return true;
    }

    /** @param which 0 for her right, 1 up, 2 ahead; @param part 0 to 2 for x, y, z; @return that axis in the world */
    public float axis(int which, int part) {
        return (float) axes[which * 3 + part];
    }

    /**
     * Reads one picture's view.
     *
     * @param clip the matrix from a world direction to clip space, column by column, 16 numbers
     * @param height the picture's height, pixels
     * @return whether the view can be used; a picture whose projection is not finite or has no inverse cannot
     */
    public boolean look(float[] clip, int height) {
        // A direction d lands at (clip.x / clip.w, clip.y / clip.w): undo those three rows, and leave the depth out.
        double a = clip[0];
        double b = clip[4];
        double c = clip[8];
        double d = clip[1];
        double e = clip[5];
        double f = clip[9];
        double g = clip[3];
        double h = clip[7];
        double i = clip[11];
        double determinant = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1e-12 || height <= 0) {
            return false;
        }
        inverse[0] = (e * i - f * h) / determinant;
        inverse[1] = (f * g - d * i) / determinant;
        inverse[2] = (d * h - e * g) / determinant;
        inverse[3] = (c * h - b * i) / determinant;
        inverse[4] = (a * i - c * g) / determinant;
        inverse[5] = (b * g - a * h) / determinant;
        inverse[6] = (b * f - c * e) / determinant;
        inverse[7] = (c * d - a * f) / determinant;
        inverse[8] = (a * e - b * d) / determinant;
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) {
                rays[column * 3 + row] = (float) (axes[row * 3] * inverse[column * 3]
                        + axes[row * 3 + 1] * inverse[column * 3 + 1] + axes[row * 3 + 2] * inverse[column * 3 + 2]);
            }
        }
        pixel = (float) (2 * Math.sqrt(inverse[3] * inverse[3] + inverse[4] * inverse[4] + inverse[5] * inverse[5])
                / height);
        return true;
    }
}
