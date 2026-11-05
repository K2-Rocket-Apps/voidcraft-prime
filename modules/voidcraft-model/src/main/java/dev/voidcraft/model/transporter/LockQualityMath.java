package dev.voidcraft.model.transporter;

/**
 * How good a transporter lock is (plan section 10.5; thresholds ADR-0156 D6).
 *
 * <p>{@code q = clamp(sensor × range × motion × hardware × interference × emitter × buffer, 0, 1)}. It is a gate,
 * never a dice roll: a lock at or above {@link #STABLE} may energize, one in {@code [REFUSE, STABLE)} may energize only
 * an emergency recall, and below {@link #REFUSE} nothing may. The sensor factor is the sensor model's confidence
 * without its own range term, so range is counted once.
 */
public final class LockQualityMath {

    /** At or above: stable, energize allowed. */
    public static final double STABLE = 0.75;
    /** Below: refused. Between this and {@link #STABLE}: unstable. */
    public static final double REFUSE = 0.60;
    /** Angular rate at which a target's motion factor reaches its floor, in radians a second. */
    public static final double MAX_ANGULAR_RATE = 2.0;
    /** Acceleration at which a target's motion factor reaches its floor, in metres a second squared. */
    public static final double MAX_ACCELERATION = 40.0;
    /** The buffer's stability factor. */
    public static final double BUFFER_FACTOR = 1.05;
    /** A pad with no working emitter over it, where its core class allows that. */
    public static final double NO_EMITTER_FACTOR = 0.85;

    private LockQualityMath() {
    }

    /**
     * @param distanceMetres distance to the destination
     * @param rangeMetres the core's nominal range
     * @return {@code 1 − 0.5 (d/R)²}, and 0 beyond the range
     */
    public static double rangeFactor(double distanceMetres, double rangeMetres) {
        if (!(rangeMetres > 0) || !Double.isFinite(rangeMetres) || !(distanceMetres >= 0)
                || !Double.isFinite(distanceMetres)) {
            throw new IllegalArgumentException("range must be finite and positive, distance finite and non-negative");
        }
        if (distanceMetres > rangeMetres) {
            return 0.0;
        }
        double share = distanceMetres / rangeMetres;
        return 1.0 - 0.5 * share * share;
    }

    /**
     * @param angularRate the target's angular speed, rad/s
     * @param acceleration the target's linear acceleration, m/s²
     * @return {@code clamp(1 − ω/ω_max − a/a_max, 0.5, 1)}
     */
    public static double motionFactor(double angularRate, double acceleration) {
        double factor = 1.0 - Math.abs(angularRate) / MAX_ANGULAR_RATE - Math.abs(acceleration) / MAX_ACCELERATION;
        return Math.max(0.5, Math.min(1.0, factor));
    }

    /**
     * @param band 0 none, 1 light, 2 moderate, 3 severe
     * @return 1.0, 0.85, 0.6 or 0
     */
    public static double interferenceFactor(int band) {
        return switch (band) {
            case 0 -> 1.0;
            case 1 -> 0.85;
            case 2 -> 0.6;
            case 3 -> 0.0;
            default -> throw new IllegalArgumentException("interference band is 0 to 3, got " + band);
        };
    }

    /**
     * The lock's quality from the seven factors of plan section 10.5, without allocating.
     *
     * @param sensor the sensor model's confidence, without its range term
     * @param range {@link #rangeFactor}
     * @param motion {@link #motionFactor}
     * @param hardware the core's health fraction
     * @param interference {@link #interferenceFactor}
     * @param emitter 1, or {@link #NO_EMITTER_FACTOR}
     * @param buffer 1, or {@link #BUFFER_FACTOR}
     * @return the quality in [0, 1]
     */
    public static double quality(double sensor, double range, double motion, double hardware, double interference,
            double emitter, double buffer) {
        return clampProduct(check(sensor) * check(range) * check(motion) * check(hardware) * check(interference)
                * check(emitter) * check(buffer));
    }

    /**
     * The lock's quality from any list of factors (tests and diagnostics; the tick uses the seven-factor overload).
     *
     * @param factors each factor in [0, ∞); the product is clamped
     * @return the quality in [0, 1]
     */
    public static double quality(double... factors) {
        double q = 1.0;
        for (double factor : factors) {
            q *= check(factor);
        }
        return clampProduct(q);
    }

    private static double check(double factor) {
        if (!(factor >= 0) || !Double.isFinite(factor)) {
            throw new IllegalArgumentException("a lock factor must be finite and non-negative, got " + factor);
        }
        return factor;
    }

    private static double clampProduct(double q) {
        return Math.max(0.0, Math.min(1.0, q));
    }

    /**
     * @param quality a lock's quality
     * @return its band
     */
    public static Band band(double quality) {
        if (quality >= STABLE) {
            return Band.STABLE;
        }
        return quality >= REFUSE ? Band.UNSTABLE : Band.REFUSED;
    }

    /**
     * The farthest distance at which every other factor at 1 still gives a stable lock.
     *
     * @param rangeMetres the nominal range
     * @param withBuffer whether a pattern buffer's factor applies
     * @return metres
     */
    public static double effectiveRange(double rangeMetres, boolean withBuffer) {
        if (!(rangeMetres > 0) || !Double.isFinite(rangeMetres)) {
            throw new IllegalArgumentException("range must be finite and positive, got " + rangeMetres);
        }
        double other = withBuffer ? BUFFER_FACTOR : 1.0;
        double neededRange = Math.min(1.0, STABLE / other);
        // 1 − 0.5 s² ≥ needed  ⇔  s ≤ sqrt(2 (1 − needed))
        return rangeMetres * Math.min(1.0, Math.sqrt(2.0 * (1.0 - neededRange)));
    }

    /** A lock's band. */
    public enum Band {
        /** Energize allowed. */
        STABLE,
        /** Energize allowed only for an emergency recall. */
        UNSTABLE,
        /** Energize refused. */
        REFUSED
    }
}
