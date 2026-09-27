package dev.voidcraft.client.hud;

/**
 * The fixed magnifications a Tactical view or a full-screen viewscreen offers, and the field of view each
 * one renders with.
 *
 * <p>A zoom narrows the field of view of the camera that actually draws the picture — the player's own
 * for the Tactical console's View mode, the hull camera's for a viewscreen — and the overlay is projected
 * with that same narrowed field of view ({@link ViewPose#verticalFovDegrees}). So a marker cannot drift
 * off its target at any magnification: the picture and the marks are one projection
 * ({@code ViewZoomTest}).
 *
 * <p>Magnification is optical: at zoom {@code m} an object subtends {@code m} times as many pixels, so
 * the half-angle's tangent shrinks by {@code m} ({@link #fovDegrees}); dividing the angle itself would
 * magnify the middle of a wide view by less than it says.
 */
public final class ViewZoom {

    /** The magnifications offered, in order. */
    private static final int[] LEVELS = {1, 2, 4, 8};

    private ViewZoom() {
    }

    /** @return the least magnification, 1x */
    public static int minimum() {
        return LEVELS[0];
    }

    /** @return the greatest magnification */
    public static int maximum() {
        return LEVELS[LEVELS.length - 1];
    }

    /**
     * @param zoom the current magnification
     * @return the next one up, or the greatest
     */
    public static int in(int zoom) {
        for (int level : LEVELS) {
            if (level > zoom) {
                return level;
            }
        }
        return maximum();
    }

    /**
     * @param zoom the current magnification
     * @return the next one down, or 1x
     */
    public static int out(int zoom) {
        for (int index = LEVELS.length - 1; index >= 0; index--) {
            if (LEVELS[index] < zoom) {
                return LEVELS[index];
            }
        }
        return minimum();
    }

    /**
     * @param zoom the current magnification
     * @return the next one up, wrapping from the greatest back to 1x: what a single zoom button steps to
     */
    public static int cycle(int zoom) {
        return zoom >= maximum() ? minimum() : in(zoom);
    }

    /**
     * The vertical field of view a camera renders with at a magnification.
     *
     * @param baseDegrees the field of view at 1x, strictly between 0 and 180
     * @param zoom the magnification, at least 1
     * @return degrees
     */
    public static double fovDegrees(double baseDegrees, double zoom) {
        if (!(baseDegrees > 0.0 && baseDegrees < 180.0)) {
            throw new IllegalArgumentException("base field of view must be in (0, 180), got " + baseDegrees);
        }
        if (!(zoom >= 1.0) || !Double.isFinite(zoom)) {
            throw new IllegalArgumentException("zoom must be at least 1, got " + zoom);
        }
        double half = Math.toRadians(baseDegrees) / 2.0;
        return Math.toDegrees(2.0 * Math.atan(Math.tan(half) / zoom));
    }
}
