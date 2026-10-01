package dev.voidcraft.client.helm;

/**
 * The Helm flight view's navigation plot (task #34, ADR-0099): a top-down disc, heading-up, with her at its centre
 * and her course on it.
 *
 * <p>Ahead is up and starboard is right. A point is placed at its bearing from her, less her heading, and at its
 * distance over the plot's scale. Bearings and headings are the Helm's own: degrees from {@code +Z}, clockwise seen
 * from above, so a point to her starboard is at her heading plus 90.
 */
public final class NavPlot {

    /** The plot's scales, its outer ring's radius in metres: the smallest that holds what it shows. */
    private static final double[] SCALES = {100, 250, 500, 1_000, 2_500, 5_000, 10_000, 25_000};

    private NavPlot() {
    }

    /**
     * The scale for a plot that should hold a point this far away inside its outer ring.
     *
     * @param distanceMetres the farthest point it shows; zero or less when it shows nothing but her
     * @return the outer ring's radius, metres
     */
    public static double scaleFor(double distanceMetres) {
        for (double scale : SCALES) {
            if (distanceMetres <= scale * 0.9) {
                return scale;
            }
        }
        return SCALES[SCALES.length - 1];
    }

    /**
     * The compass bearing of a world point from another, the Helm's convention.
     *
     * @param fromX from, world x
     * @param fromZ from, world z
     * @param toX to, world x
     * @param toZ to, world z
     * @return degrees, {@code [0, 360)}
     */
    public static double bearing(double fromX, double fromZ, double toX, double toZ) {
        double degrees = Math.toDegrees(Math.atan2(-(toX - fromX), toZ - fromZ));
        return degrees < 0.0 ? degrees + 360.0 : degrees;
    }

    /**
     * Where a world point falls on the plot.
     *
     * @param ownX her position, world x
     * @param ownZ her position, world z
     * @param headingDegrees her heading
     * @param pointX the point, world x
     * @param pointZ the point, world z
     * @param scaleMetres the outer ring's radius
     * @return the mark, in units of the plot's radius: {@code (0, 0)} her, {@code (0, -1)} dead ahead on the outer
     *     ring, pinned to the ring when it is farther
     */
    public static Mark place(double ownX, double ownZ, double headingDegrees, double pointX, double pointZ,
            double scaleMetres) {
        double distance = Math.hypot(pointX - ownX, pointZ - ownZ);
        double relative = Math.toRadians(bearing(ownX, ownZ, pointX, pointZ) - headingDegrees);
        double radius = scaleMetres > 0.0 ? distance / scaleMetres : 1.0;
        boolean beyond = radius > 1.0;
        double r = Math.min(radius, 1.0);
        return new Mark(Math.sin(relative) * r, -Math.cos(relative) * r, distance, beyond);
    }

    /**
     * A point on the plot.
     *
     * @param x across, in units of the plot's radius: positive to starboard
     * @param y down, in units of the plot's radius: negative ahead
     * @param distanceMetres how far it is from her
     * @param beyond whether it lies past the outer ring, and is drawn on it
     */
    public record Mark(double x, double y, double distanceMetres, boolean beyond) {
    }
}
