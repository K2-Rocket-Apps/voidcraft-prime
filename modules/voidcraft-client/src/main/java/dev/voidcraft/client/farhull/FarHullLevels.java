package dev.voidcraft.client.farhull;

/**
 * Which level of a far hull to draw: the coarsest whose cells still project to no more than {@link #CELL_PIXELS} on
 * screen, so a hull never looks blockier than about a pixel and a half, and no finer than that so a far one costs few
 * triangles. A level is left only when its neighbour is past the limit by {@link #HYSTERESIS}, so a hull at the
 * boundary does not flicker between two.
 */
public final class FarHullLevels {
    /** The largest a drawn cell may look, in pixels. */
    public static final double CELL_PIXELS = 1.6;
    /** How far past the limit a level must be before it is left. */
    public static final double HYSTERESIS = 1.25;

    private FarHullLevels() {
    }

    /**
     * @param fovYRadians the view's vertical field of view
     * @param heightPixels the view's height in pixels
     * @return pixels a metre seen at one metre covers (divide by distance for any other)
     */
    public static double pixelsPerRadian(double fovYRadians, int heightPixels) {
        return heightPixels / (2 * Math.tan(Math.max(1e-3, fovYRadians) / 2));
    }

    /**
     * @param cellSizes each level's cell size, finest first (L0, L1, L2); a level not held is {@code NaN}
     * @param distance metres from the eye to the hull
     * @param pixelsPerRadian as {@link #pixelsPerRadian} answers
     * @param current the level drawn last frame, or -1
     * @return the level to draw, or -1 when none is held
     */
    public static int choose(double[] cellSizes, double distance, double pixelsPerRadian, int current) {
        int choice = -1;
        double d = Math.max(1, distance);
        for (int level = cellSizes.length - 1; level >= 0; level--) {
            if (Double.isNaN(cellSizes[level])) {
                continue;
            }
            double pixels = cellSizes[level] / d * pixelsPerRadian;
            double limit = CELL_PIXELS;
            if (current >= 0 && level > current) {
                limit = CELL_PIXELS / HYSTERESIS; // coarser than now: only once it is clearly fine enough
            } else if (current >= 0 && level == current) {
                limit = CELL_PIXELS * HYSTERESIS; // what is drawn now: kept until clearly too blocky
            }
            if (pixels <= limit) {
                return level;
            }
            choice = level;
        }
        return choice;
    }

    /**
     * The cell sizes to expect before any level has arrived, from her radius: the server's finest grid is at most
     * 128 cells along her longest side, and each level doubles the cell.
     *
     * @param radius her radius, metres
     * @return L0 to L2's expected cell sizes
     */
    public static double[] expected(double radius) {
        double finest = Math.max(1, Math.ceil(2 * radius / 128));
        return new double[] {finest, 2 * finest, 4 * finest};
    }

    /**
     * @param radius her radius
     * @param distance metres to her
     * @param pixelsPerRadian as {@link #pixelsPerRadian} answers
     * @return her apparent radius in pixels
     */
    public static double apparentPixels(double radius, double distance, double pixelsPerRadian) {
        return radius / Math.max(1, distance) * pixelsPerRadian;
    }
}
