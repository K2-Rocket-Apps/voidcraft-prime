package dev.voidcraft.model.survey;

import dev.voidcraft.model.sensor.ScanThresholds;
import java.util.Objects;

/**
 * How strong a return one space object gives one instrument (plan 8.2): {@code ScanProgression}'s range and arc
 * falloff, with the object's apparent size in the place a hull's emission gain takes. Pure and deterministic.
 */
public final class SurveySignal {

    /** An object whose radius is this many thousandths of its distance looks as big as anything can. */
    private static final long FULL_SIZE_RADIUS_PER_KM = 50;

    private SurveySignal() {
    }

    /**
     * @param radiusMetres the object's radius
     * @param distanceMetres how far away it is
     * @return how large it looks, 0 to 1000: a 50 m radius at 1 km is full size
     */
    public static int apparentSizePermille(long radiusMetres, double distanceMetres) {
        if (radiusMetres <= 0) {
            return 0;
        }
        double distance = Math.max(1.0, distanceMetres);
        long permille = Math.round(radiusMetres * 1_000_000.0 / (FULL_SIZE_RADIUS_PER_KM * distance));
        return (int) Math.max(0L, Math.min(1000L, permille));
    }

    /**
     * @param rangeMetres how far the object is from the instrument
     * @param maxRangeMetres the instrument's reach
     * @param aspectDegrees the angle between its boresight and the object
     * @param arcDegrees the instrument's full cone; 360 or more has no arc loss
     * @param sizePermille the object's apparent size
     * @param thresholds the edge-of-arc floor and the gain a full-size object earns
     * @return the signal, 0 to 1000; 0 outside the envelope
     */
    public static int signalPermille(double rangeMetres, double maxRangeMetres, double aspectDegrees,
            double arcDegrees, int sizePermille, ScanThresholds thresholds) {
        Objects.requireNonNull(thresholds, "thresholds");
        if (!(maxRangeMetres > 0) || !(rangeMetres <= maxRangeMetres) || rangeMetres < 0) {
            return 0;
        }
        long aspect = 1000;
        if (arcDegrees < 360) {
            double halfArc = arcDegrees / 2.0;
            if (aspectDegrees > halfArc) {
                return 0;
            }
            long loss = Math.round((1000.0 - thresholds.edgeAspectPermille()) * aspectDegrees / halfArc);
            aspect = Math.max(thresholds.edgeAspectPermille(), 1000L - loss);
        }
        long falloff = Math.max(0L, 1000L - Math.round(rangeMetres * 1000.0 / maxRangeMetres));
        long signal = 1000L * falloff / 1000L * aspect / 1000L;
        long gain = 1000L + (long) Math.max(0, Math.min(1000, sizePermille)) * thresholds.emissionGainPermille()
                / 1000L;
        return (int) Math.max(0L, Math.min(1000L, signal * gain / 1000L));
    }
}
