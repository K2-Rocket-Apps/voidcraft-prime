package dev.voidcraft.model.shield;

/**
 * Complete Issue #22 balance configuration for shield frequency modulation and the
 * match-distance-to-bypass curve.
 *
 * <p>Every threshold the frequency step and impact resolution enforce is a field here, never a
 * constant inside {@link ShieldFrequencyMath}, matching {@link ShieldTuning}'s rule: an operator
 * rebalances a server without a code change, and a test can prove which zone did the work. The
 * approximately-50%-bypass-on-an-excellent-match target named in the issue is
 * {@link #excellentBypassPermille}, ordinary data, not an architectural constant. The design
 * frequency range is fixed at {@link #MIN_FREQUENCY_DECI_GHZ}..{@link #MAX_FREQUENCY_DECI_GHZ}
 * (1.0..100.0 GHz in tenths), because a per-server-configurable physical unit range would make
 * two servers' "1.0 GHz" incomparable for no gameplay benefit; every zone width and bypass value
 * inside that fixed range remains data. Distances and frequencies are exact integers in tenths of
 * a GHz so the curve is deterministic and boundary-testable without floating-point comparison.
 *
 * @param modulationAmplitudeDeciGhz how far the radiated frequency swings from the commanded
 *     target at the extremes of its oscillation, non-negative, at most half the design span
 * @param modulationPeriodTicks ticks for one full oscillation cycle, positive
 * @param excellentMatchDeciGhz distance at or below which a match is excellent, non-negative
 * @param partialMatchDeciGhz distance at or below which a match is partial, greater than
 *     {@link #excellentMatchDeciGhz}
 * @param poorMatchDeciGhz distance at or below which a match is poor; greater distance is
 *     out-of-range, greater than {@link #partialMatchDeciGhz}
 * @param excellentBypassPermille thousandths of incoming energy that skip the shield on an
 *     excellent match, 0..1000
 * @param partialBypassPermille thousandths on a partial match, at most
 *     {@link #excellentBypassPermille}
 * @param poorBypassPermille thousandths on a poor match, at most {@link #partialBypassPermille}
 * @param outOfRangeBypassPermille thousandths beyond {@link #poorMatchDeciGhz}, at most
 *     {@link #poorBypassPermille}
 * @param maxReinforcementPermille the hardest commanded reinforcement level, of nominal, 0..1000
 * @param reinforcementReductionPerHundredPermille bypass permille removed per one hundred permille
 *     of commanded reinforcement, non-negative
 * @param heavyImpactPermilleOfCapacity absorbed energy at or above this permille of nominal
 *     capacity in one impact is a heavy hit rather than a weak one, positive
 */
public record ShieldFrequencyTuning(
        int modulationAmplitudeDeciGhz,
        int modulationPeriodTicks,
        int excellentMatchDeciGhz,
        int partialMatchDeciGhz,
        int poorMatchDeciGhz,
        int excellentBypassPermille,
        int partialBypassPermille,
        int poorBypassPermille,
        int outOfRangeBypassPermille,
        int maxReinforcementPermille,
        int reinforcementReductionPerHundredPermille,
        int heavyImpactPermilleOfCapacity) {

    /** The planned design range floor: 1.0 GHz, in tenths. */
    public static final int MIN_FREQUENCY_DECI_GHZ = 10;

    /** The planned design range ceiling: 100.0 GHz, in tenths. */
    public static final int MAX_FREQUENCY_DECI_GHZ = 1000;

    /** The full design span in tenths of a GHz. */
    public static final int FREQUENCY_SPAN_DECI_GHZ = MAX_FREQUENCY_DECI_GHZ - MIN_FREQUENCY_DECI_GHZ;

    public ShieldFrequencyTuning {
        if (modulationAmplitudeDeciGhz < 0 || modulationAmplitudeDeciGhz > FREQUENCY_SPAN_DECI_GHZ / 2) {
            throw new IllegalArgumentException(
                    "modulation amplitude must be in [0, " + (FREQUENCY_SPAN_DECI_GHZ / 2)
                            + "], got " + modulationAmplitudeDeciGhz);
        }
        if (modulationPeriodTicks <= 0) {
            throw new IllegalArgumentException(
                    "modulation period must be positive, got " + modulationPeriodTicks);
        }
        if (excellentMatchDeciGhz < 0 || excellentMatchDeciGhz >= partialMatchDeciGhz
                || partialMatchDeciGhz >= poorMatchDeciGhz
                || poorMatchDeciGhz > FREQUENCY_SPAN_DECI_GHZ) {
            throw new IllegalArgumentException(
                    "match zone thresholds must satisfy 0 <= excellent < partial < poor <= "
                            + FREQUENCY_SPAN_DECI_GHZ);
        }
        if (excellentBypassPermille < 0 || excellentBypassPermille > 1000) {
            throw new IllegalArgumentException(
                    "excellent bypass permille must be 0..1000, got " + excellentBypassPermille);
        }
        if (partialBypassPermille < 0 || partialBypassPermille > excellentBypassPermille) {
            throw new IllegalArgumentException(
                    "partial bypass permille must be 0.." + excellentBypassPermille
                            + ", got " + partialBypassPermille);
        }
        if (poorBypassPermille < 0 || poorBypassPermille > partialBypassPermille) {
            throw new IllegalArgumentException(
                    "poor bypass permille must be 0.." + partialBypassPermille
                            + ", got " + poorBypassPermille);
        }
        if (outOfRangeBypassPermille < 0 || outOfRangeBypassPermille > poorBypassPermille) {
            throw new IllegalArgumentException(
                    "out-of-range bypass permille must be 0.." + poorBypassPermille
                            + ", got " + outOfRangeBypassPermille);
        }
        if (maxReinforcementPermille < 0 || maxReinforcementPermille > 1000) {
            throw new IllegalArgumentException(
                    "max reinforcement permille must be 0..1000, got " + maxReinforcementPermille);
        }
        if (reinforcementReductionPerHundredPermille < 0) {
            throw new IllegalArgumentException(
                    "reinforcement reduction must not be negative, got "
                            + reinforcementReductionPerHundredPermille);
        }
        if (heavyImpactPermilleOfCapacity <= 0 || heavyImpactPermilleOfCapacity > 1000) {
            throw new IllegalArgumentException(
                    "heavy impact permille must be in (0, 1000], got "
                            + heavyImpactPermilleOfCapacity);
        }
    }

    /**
     * The shipped default balance: an excellent match (within 0.5 GHz) bypasses about 50%, a
     * partial match (within 2.0 GHz) bypasses 20%, a poor match (within 5.0 GHz) bypasses 5%, and
     * anything farther, or out of the design range, is fully absorbed. Full reinforcement removes
     * 400 permille of bypass. A single impact absorbing at least a quarter of nominal capacity is
     * heavy. Oscillation amplitude ships at zero — a region's radiated frequency equals its
     * commanded target and holds there — so an idle quadrant matches ADR-0021 D5's "no churn"
     * property exactly; an operator opts into visible drift/shimmer with a positive amplitude.
     *
     * @return the default configuration
     */
    public static ShieldFrequencyTuning defaults() {
        return new ShieldFrequencyTuning(
                0, 200,
                5, 20, 50,
                500, 200, 50, 0,
                1000, 40,
                250);
    }
}
