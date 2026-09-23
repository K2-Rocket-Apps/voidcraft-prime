package dev.voidcraft.model.atmosphere;

import java.util.Locale;
import java.util.Objects;

/**
 * One pressure-interlock decision, and the pure arithmetic that reached it.
 *
 * <p>ADR-0034 publishes a pressure per compartment; this is the rule that turns two of them into
 * "you may not open that". The rule is the whole of the interlock: an aperture whose sides differ
 * by more than the threshold refuses to open, because opening it would move the difference into
 * whichever compartment is lower — which for an exterior door is space, and for the crew on the
 * other side of it is the end of the shift.
 *
 * <p><b>The comparison is strictly greater than.</b> At exactly the threshold the door opens.
 * That is a deliberate choice rather than an accident of an operator: the threshold is the largest
 * differential a door is <em>rated</em> to open across, and a rule that refused its own rating
 * would mean the documented number was never the number. The airlock cycle equalises to at or
 * below this value and then opens, so "at the threshold" is the ordinary successful case and not
 * an edge nobody reaches.
 *
 * <p>Both sides in vacuum is the other boundary worth naming: two zeroes differ by zero, zero is
 * not greater than a positive threshold, and the door opens. A lock that could not open its own
 * exterior door once it had finished evacuating would be a lock that never works.
 *
 * @param verdict what was decided
 * @param differentialPascals {@code highest - lowest}, never negative
 * @param highestPascals the highest pressure among the aperture's sides
 * @param lowestPascals the lowest pressure among the aperture's sides; vacuum counts as one side
 *     at zero
 * @param thresholdPascals the rating the differential was compared against
 */
public record PressureInterlock(
        InterlockVerdict verdict,
        double differentialPascals,
        double highestPascals,
        double lowestPascals,
        double thresholdPascals) {

    public PressureInterlock {
        Objects.requireNonNull(verdict, "verdict");
        requireFiniteNonNegative(differentialPascals, "differential");
        requireFiniteNonNegative(highestPascals, "highest");
        requireFiniteNonNegative(lowestPascals, "lowest");
        requireFiniteNonNegative(thresholdPascals, "threshold");
        if (lowestPascals > highestPascals) {
            throw new IllegalArgumentException(
                    "lowest " + lowestPascals + " exceeds highest " + highestPascals);
        }
    }

    /**
     * A decision that was never taken: nothing asked this door to open.
     *
     * @return the not-evaluated report
     */
    public static PressureInterlock notEvaluated() {
        return new PressureInterlock(InterlockVerdict.NOT_EVALUATED, 0.0, 0.0, 0.0, 0.0);
    }

    /**
     * Decide whether an aperture between two pressures may open.
     *
     * @param highestPascals the highest pressure among the aperture's sides
     * @param lowestPascals the lowest pressure among the aperture's sides
     * @param thresholdPascals the rating, not negative
     * @param override whether a manual override is forcing the door
     * @return the decision, carrying the numbers that reached it
     */
    public static PressureInterlock decide(
            double highestPascals,
            double lowestPascals,
            double thresholdPascals,
            boolean override) {
        requireFiniteNonNegative(highestPascals, "highest");
        requireFiniteNonNegative(lowestPascals, "lowest");
        requireFiniteNonNegative(thresholdPascals, "threshold");
        double highest = Math.max(highestPascals, lowestPascals);
        double lowest = Math.min(highestPascals, lowestPascals);
        double differential = highest - lowest;
        InterlockVerdict verdict;
        if (differential <= thresholdPascals) {
            verdict = InterlockVerdict.PERMITTED;
        } else {
            verdict = override ? InterlockVerdict.OVERRIDDEN : InterlockVerdict.REFUSED_DIFFERENTIAL;
        }
        return new PressureInterlock(verdict, differential, highest, lowest, thresholdPascals);
    }

    /** Whether the door may move on this decision. */
    public boolean permitsOpening() {
        return verdict == InterlockVerdict.PERMITTED || verdict == InterlockVerdict.OVERRIDDEN;
    }

    /** Whether this decision refused an opening that was actually asked for. */
    public boolean refused() {
        return verdict == InterlockVerdict.REFUSED_DIFFERENTIAL;
    }

    @Override
    public String toString() {
        return String.format(
                Locale.ROOT,
                "interlock[%s, d=%.1f Pa, %.1f/%.1f Pa, rated %.1f Pa]",
                verdict, differentialPascals, highestPascals, lowestPascals, thresholdPascals);
    }

    private static void requireFiniteNonNegative(double value, String what) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(
                    what + " must be finite and not negative, got " + value);
        }
    }
}
