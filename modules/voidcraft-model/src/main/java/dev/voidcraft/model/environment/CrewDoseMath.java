package dev.voidcraft.model.environment;

/**
 * Ionizing dose transmitted into a hull.
 *
 * <p>The rate is the bolometric solar multiple, times the star's radiation index, times whatever
 * the shield and the hull did not stop, times the configured nanogray per solar second. Suit
 * modules and compartment walls are later multipliers on the same rate.
 */
public final class CrewDoseMath {

    private CrewDoseMath() {
    }

    /**
     * Transmitted dose rate.
     *
     * @param solarMultiples bolometric flux relative to the solar constant
     * @param radiationIndexPermille the source's ionizing index; 1000 is Sol
     * @param radiationBlockPermille fraction the shield stops
     * @param hullAttenuationPermille fraction the hull stops for crew inside
     * @param tuning the nanogray per unattenuated solar second
     * @return nanogray per second
     */
    public static double rateNanoGrayPerSecond(
            double solarMultiples,
            int radiationIndexPermille,
            int radiationBlockPermille,
            int hullAttenuationPermille,
            EnvironmentTuning tuning) {
        if (!Double.isFinite(solarMultiples) || solarMultiples < 0.0) {
            throw new IllegalArgumentException(
                    "solarMultiples must be finite and non-negative, got " + solarMultiples);
        }
        if (radiationIndexPermille < 0 || radiationIndexPermille > StellarProfile.MAX_RADIATION_INDEX_PERMILLE) {
            throw new IllegalArgumentException(
                    "radiationIndexPermille out of range, got " + radiationIndexPermille);
        }
        EnvironmentProtection.requirePermille(radiationBlockPermille, "radiationBlockPermille");
        EnvironmentProtection.requirePermille(hullAttenuationPermille, "hullAttenuationPermille");
        double transmitted = solarMultiples
                * (radiationIndexPermille / 1_000.0)
                * ((1_000 - radiationBlockPermille) / 1_000.0)
                * ((1_000 - hullAttenuationPermille) / 1_000.0);
        return transmitted * tuning.doseNanoGrayPerSolarSecond();
    }

    /**
     * Advances a body's dose: it accumulates under exposure and halves every recovery half-life while
     * the transmitted rate is below the recovery threshold.
     *
     * @param state the dose so far
     * @param rateNanoGrayPerSecond the transmitted rate
     * @param elapsedSeconds the interval
     * @param tuning the recovery threshold and half-life
     * @return the updated dose
     */
    public static CrewDoseState advance(
            CrewDoseState state, double rateNanoGrayPerSecond, double elapsedSeconds, EnvironmentTuning tuning) {
        if (rateNanoGrayPerSecond >= tuning.recoveryBelowNanoGrayPerSecond() || elapsedSeconds == 0.0
                || state.accumulatedNanoGray() == 0L) {
            return advance(state, rateNanoGrayPerSecond, elapsedSeconds);
        }
        double kept = Math.pow(0.5, elapsedSeconds / tuning.doseRecoveryHalfLifeSeconds());
        CrewDoseState healed = new CrewDoseState(Math.round(state.accumulatedNanoGray() * kept));
        return advance(healed, rateNanoGrayPerSecond, elapsedSeconds);
    }

    /**
     * Another external ionizing rate (a radiation belt) reaching the crew through the same shields and hull.
     *
     * @param externalNanoGrayPerSecond rate outside the hull
     * @param radiationBlockPermille fraction the shield stops
     * @param hullAttenuationPermille fraction the hull stops
     * @return nanogray per second reaching the crew
     */
    public static double transmittedExternal(
            double externalNanoGrayPerSecond, int radiationBlockPermille, int hullAttenuationPermille) {
        EnvironmentProtection.requirePermille(radiationBlockPermille, "radiationBlockPermille");
        EnvironmentProtection.requirePermille(hullAttenuationPermille, "hullAttenuationPermille");
        return externalNanoGrayPerSecond * ((1_000 - radiationBlockPermille) / 1_000.0)
                * ((1_000 - hullAttenuationPermille) / 1_000.0);
    }

    /**
     * Adds a rate over an interval without overflowing.
     *
     * @param state the dose so far
     * @param rateNanoGrayPerSecond the transmitted rate
     * @param elapsedSeconds the interval
     * @return the updated dose; the same instance when nothing is added
     */
    public static CrewDoseState advance(CrewDoseState state, double rateNanoGrayPerSecond, double elapsedSeconds) {
        if (!Double.isFinite(rateNanoGrayPerSecond) || rateNanoGrayPerSecond < 0.0) {
            throw new IllegalArgumentException("rate must be finite and non-negative");
        }
        if (!Double.isFinite(elapsedSeconds) || elapsedSeconds < 0.0) {
            throw new IllegalArgumentException("elapsedSeconds must be finite and non-negative");
        }
        if (rateNanoGrayPerSecond == 0.0 || elapsedSeconds == 0.0 || state.accumulatedNanoGray() == Long.MAX_VALUE) {
            return state;
        }
        double added = rateNanoGrayPerSecond * elapsedSeconds;
        if (added >= Long.MAX_VALUE - state.accumulatedNanoGray()) {
            return new CrewDoseState(Long.MAX_VALUE);
        }
        long next = state.accumulatedNanoGray() + Math.round(added);
        if (next == state.accumulatedNanoGray()) {
            return state;
        }
        return new CrewDoseState(next);
    }
}
