package dev.voidcraft.model.environment;

/**
 * Where a crew dose sits.
 *
 * <p>Acute is a rate, so it can lead the accumulated dose: a sudden close approach warns and
 * hurts before the integral catches up. The other bands are accumulated dose.
 */
public enum RadiationBand {
    /** Below notice. */
    CLEAR,
    /** Accumulated dose has reached notice. */
    NOTICE,
    /** Accumulated dose has reached strain. */
    STRAIN,
    /** Accumulated dose has reached harm. */
    HARM,
    /** The instantaneous rate is at or above the acute threshold. */
    ACUTE;

    /**
     * The band for a rate and an accumulated dose. Acute wins.
     *
     * @param rateNanoGrayPerSecond the transmitted dose rate
     * @param accumulatedNanoGray the dose already taken
     * @param tuning the thresholds
     * @return the band
     */
    public static RadiationBand of(double rateNanoGrayPerSecond, long accumulatedNanoGray, EnvironmentTuning tuning) {
        if (rateNanoGrayPerSecond >= tuning.acuteNanoGrayPerSecond()) {
            return ACUTE;
        }
        if (accumulatedNanoGray >= tuning.harmDoseNanoGray()) {
            return HARM;
        }
        if (accumulatedNanoGray >= tuning.strainDoseNanoGray()) {
            return STRAIN;
        }
        if (accumulatedNanoGray >= tuning.noticeDoseNanoGray()) {
            return NOTICE;
        }
        return CLEAR;
    }

    /**
     * Whether this band is past a warning the crew should already have seen.
     *
     * @return true for strain, harm and acute
     */
    public boolean hurts() {
        return this == STRAIN || this == HARM || this == ACUTE;
    }
}
