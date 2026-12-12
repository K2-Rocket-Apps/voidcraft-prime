package dev.voidcraft.contract.bridge;

import java.util.Locale;

/**
 * Issue #682 (D6) and #685 (E3): one gravity generator's inertial damper on Engineering's own station display, as
 * {@code /voidcraftdev dampers} reads it: what it takes off its crew, how much of a crash pulse it can still absorb,
 * and why that is less than its class allows. Rides only inside an {@link EngineeringStationProjection} a
 * POWER-permitted seat already receives.
 *
 * @param generator the generator's component key
 * @param accelerationDecis the acceleration it takes off its crew now, tenths of m/s^2, at most {@link #MAX_DECIS}
 * @param pulseDecis the pulse it absorbs when full, tenths of m/s, at most {@link #MAX_DECIS}
 * @param headroomDecis the pulse it can still absorb, tenths of m/s, at most {@code pulseDecis}
 * @param servedPermille the share of its demand its network serves, thousandths
 * @param healthPermille its health, thousandths
 */
public record DamperRowProjection(long generator, int accelerationDecis, int pulseDecis, int headroomDecis,
        int servedPermille, int healthPermille) {

    /** The largest tenths value carried: 6,553.5. */
    public static final int MAX_DECIS = 65_535;

    public DamperRowProjection {
        if (generator <= 0) {
            throw new IllegalArgumentException("a generator key is positive: " + generator);
        }
        check(accelerationDecis, MAX_DECIS, "acceleration");
        check(pulseDecis, MAX_DECIS, "pulse");
        check(headroomDecis, pulseDecis, "headroom");
        check(servedPermille, 1000, "served");
        check(healthPermille, 1000, "health");
    }

    private static void check(int value, int max, String what) {
        if (value < 0 || value > max) {
            throw new IllegalArgumentException(what + " is outside 0.." + max + ": " + value);
        }
    }

    /**
     * @param value a non-negative quantity
     * @return tenths of it, clamped into what the wire carries
     */
    public static int decis(double value) {
        if (!Double.isFinite(value) || value <= 0) {
            return 0;
        }
        return (int) Math.min(MAX_DECIS, Math.round(value * 10));
    }

    /**
     * @param fraction a fraction
     * @return thousandths of it, clamped to 0..1000
     */
    public static int permille(double fraction) {
        if (!Double.isFinite(fraction) || fraction <= 0) {
            return 0;
        }
        return (int) Math.min(1000, Math.round(fraction * 1000));
    }

    /** @return Engineering's words, e.g. {@code DAMPER 12: 30.0 m/s2, pulse 9.5/15.0 m/s, power 100%, health 100%} */
    public String words() {
        return String.format(Locale.ROOT, "DAMPER %d: %.1f m/s2, pulse %.1f/%.1f m/s, power %d%%, health %d%%",
                generator, accelerationDecis / 10.0, headroomDecis / 10.0, pulseDecis / 10.0, servedPermille / 10,
                healthPermille / 10);
    }
}
