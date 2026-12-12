package dev.voidcraft.model.collision;

/**
 * The one joule-to-EU exchange rate and its bound (owner decision D-06, Issue #660): {@code euPerRate} EU for every
 * {@code joulesPerRate} joules, separate from weapons and never 1:1. The version is stored with every conversion
 * (see {@link MechanicalToGameEnergy.Converted}) so that a later change never rewrites what an episode already
 * converted.
 *
 * @param version the calibration's version, 1 or more
 * @param euPerRate EU granted per {@code joulesPerRate} joules, {@code 1..}{@value #RATE_CEILING}
 * @param joulesPerRate joules that grant {@code euPerRate} EU, {@code 1..}{@value #RATE_CEILING}
 * @param maxEuPerConversion the most EU one conversion may grant; larger results saturate here,
 *     {@code 1..}{@value #EU_CEILING}
 */
public record CollisionCalibration(int version, long euPerRate, long joulesPerRate, long maxEuPerConversion) {

    /** The largest numerator or denominator of the rate. Keeps every intermediate product inside a long. */
    public static final long RATE_CEILING = 1L << 31;
    /** The largest saturation bound, in EU. */
    public static final long EU_CEILING = 1L << 53;

    public CollisionCalibration {
        if (version < 1) {
            throw new IllegalArgumentException("calibration version must be 1 or more, got " + version);
        }
        if (euPerRate < 1 || euPerRate > RATE_CEILING) {
            throw new IllegalArgumentException("EU per rate must be 1.." + RATE_CEILING + ", got " + euPerRate);
        }
        if (joulesPerRate < 1 || joulesPerRate > RATE_CEILING) {
            throw new IllegalArgumentException("joules per rate must be 1.." + RATE_CEILING + ", got "
                    + joulesPerRate);
        }
        if (euPerRate == joulesPerRate) {
            throw new IllegalArgumentException("one EU must not equal one joule (owner decision D-06): the rate is "
                    + euPerRate + " EU per " + joulesPerRate + " J");
        }
        if (maxEuPerConversion < 1 || maxEuPerConversion > EU_CEILING) {
            throw new IllegalArgumentException("max EU per conversion must be 1.." + EU_CEILING + ", got "
                    + maxEuPerConversion);
        }
    }
}
