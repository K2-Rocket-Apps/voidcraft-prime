package dev.voidcraft.client.lock;

/**
 * The geometry of the acquisition arc: a ring of {@link #SEGMENTS} segments that fills clockwise
 * from twelve o'clock as progress rises.
 *
 * <p>The engine gives a screen no arc primitive, only filled rectangles, so the arc is a ring of
 * small squares. Deciding which are lit and where each sits is pure arithmetic, kept here so it is
 * proved without a screen and so the renderer is left with nothing to get wrong but drawing.
 */
public final class LockArc {

    /** How many segments make the ring. */
    public static final int SEGMENTS = 32;

    /** Absorbs floating-point error at exact segment boundaries. */
    private static final double EPSILON = 1e-9;

    private LockArc() {
    }

    /**
     * How many whole segments progress has filled.
     *
     * @param fraction progress in {@code [0, 1]}; anything outside is clamped, and NaN is zero
     * @return {@code 0} through {@link #SEGMENTS}; the ring is only full at full progress
     */
    public static int litSegments(double fraction) {
        return (int) Math.floor(clamp(fraction) * SEGMENTS + EPSILON);
    }

    /**
     * How far through the segment currently being filled progress is.
     *
     * @param fraction progress in {@code [0, 1]}; anything outside is clamped, and NaN is zero
     * @return the fraction of the next segment to draw, in {@code [0, 1)}, zero at full progress
     */
    public static double partialSegment(double fraction) {
        double clamped = clamp(fraction);
        if (clamped >= 1.0) {
            return 0.0;
        }
        double position = clamped * SEGMENTS;
        return Math.max(0.0, position - Math.floor(position + EPSILON));
    }

    /**
     * The horizontal offset of a segment from the ring's centre.
     *
     * @param segment the segment, {@code 0} at twelve o'clock, increasing clockwise
     * @param radius the ring's radius in pixels
     * @return the offset, in whole pixels, positive to the right
     */
    public static int offsetX(int segment, int radius) {
        return (int) Math.round(radius * Math.sin(angle(segment)));
    }

    /**
     * The vertical offset of a segment from the ring's centre.
     *
     * @param segment the segment, {@code 0} at twelve o'clock, increasing clockwise
     * @param radius the ring's radius in pixels
     * @return the offset, in whole pixels, positive downwards, as screen space is
     */
    public static int offsetY(int segment, int radius) {
        return (int) Math.round(-radius * Math.cos(angle(segment)));
    }

    private static double angle(int segment) {
        return 2.0 * Math.PI * segment / SEGMENTS;
    }

    private static double clamp(double fraction) {
        if (Double.isNaN(fraction)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, fraction));
    }
}
