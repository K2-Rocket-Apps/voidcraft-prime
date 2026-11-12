package dev.voidcraft.client.transporter;

import java.util.Optional;

/**
 * Where Technical and Cutaway mode's overlays stand on the transporter hologram (plan section 6.5, ADR-0152 Amendment
 * 18), in the drawn ship's model space: the shield-path line's end at a face, the scan sweep's plane, and the scale
 * bar's length. Pure; what is drawn comes from the server's view, and this only places it.
 */
public final class TransporterHoloOverlays {

    /** The scan sweep's rate: half a sweep a second (plan section 6.5's 0.5 Hz). */
    public static final double SWEEP_HZ = 0.5;

    /** The scale bar's lengths, metres: the longest one that fits is drawn. */
    static final int[] SCALE_METRES = {1, 2, 5, 10, 20, 50, 100, 200, 500};

    private TransporterHoloOverlays() {
    }

    /**
     * The point where a beam from {@code from} meets one face of the ship's box: {@code from} with its coordinate on
     * the face's axis moved onto the face (a shield region's outward axis: +Z forward, -Z aft, +X port, -X starboard,
     * +Y dorsal, -Y ventral), the others clamped into the box.
     *
     * @param min the box's least corner, model space
     * @param max the box's greatest corner, model space (exclusive cell edge)
     * @param region the face, a {@code ShieldRegion} ordinal
     * @param from where the line starts, model space
     * @return the point on the face
     */
    public static double[] facePoint(double[] min, double[] max, int region, double[] from) {
        if (region < 0 || region > 5) {
            throw new IllegalArgumentException("not a shield region: " + region);
        }
        double[] at = {clamp(from[0], min[0], max[0]), clamp(from[1], min[1], max[1]), clamp(from[2], min[2], max[2])};
        switch (region) {
            case 0 -> at[2] = max[2];
            case 1 -> at[2] = min[2];
            case 2 -> at[0] = max[0];
            case 3 -> at[0] = min[0];
            case 4 -> at[1] = max[1];
            default -> at[1] = min[1];
        }
        return at;
    }

    /**
     * Where the scan sweep's plane is along the ship's longest axis: moving at {@link #SWEEP_HZ} while a scan or lock
     * runs, and drawn no more once the lock is stable (plan section 6.5: "freezes when the lock is stable").
     *
     * @param seconds the screen's clock
     * @param scanning whether a scan or lock is in progress
     * @param reducedMotion whether the viewer asked for reduced motion: the plane stands at the middle
     * @return the plane's share along the axis, 0 to 1, or empty when none is drawn
     */
    public static Optional<Double> sweep(double seconds, boolean scanning, boolean reducedMotion) {
        if (!scanning) {
            return Optional.empty();
        }
        if (reducedMotion) {
            return Optional.of(0.5);
        }
        double phase = (seconds * SWEEP_HZ) % 1.0;
        // Back and forth, so it never jumps from one end to the other.
        return Optional.of(phase < 0.5 ? phase * 2.0 : 2.0 - phase * 2.0);
    }

    /**
     * @param min the box's least corner
     * @param max the box's greatest corner
     * @return the longest axis: 0 x, 1 y, 2 z
     */
    public static int longestAxis(double[] min, double[] max) {
        double x = max[0] - min[0];
        double y = max[1] - min[1];
        double z = max[2] - min[2];
        return z >= x && z >= y ? 2 : x >= y ? 0 : 1;
    }

    /**
     * The scale bar: the longest of the round lengths that is at most {@code widest} pixels on screen, and at least
     * 12 pixels.
     *
     * @param pixelsPerMetre how many screen pixels a metre of hull spans now
     * @param widest the most pixels the bar may take
     * @return the bar's length in metres, or 0 when none fits
     */
    public static int scaleMetres(double pixelsPerMetre, int widest) {
        if (!(pixelsPerMetre > 0) || !Double.isFinite(pixelsPerMetre)) {
            return 0;
        }
        int best = 0;
        for (int metres : SCALE_METRES) {
            double pixels = metres * pixelsPerMetre;
            if (pixels <= widest && pixels >= 12) {
                best = metres;
            }
        }
        return best;
    }

    /**
     * How strongly a blocked face pulses, a second's cycle; an open one is steady.
     *
     * @param open whether the face is open
     * @param seconds the screen's clock
     * @param reducedMotion whether the viewer asked for reduced motion
     * @return the line's strength, 0.4 to 1
     */
    public static double pulse(boolean open, double seconds, boolean reducedMotion) {
        if (open || reducedMotion) {
            return 1.0;
        }
        return 0.7 + 0.3 * Math.sin(seconds * Math.PI * 2);
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
