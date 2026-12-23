package dev.voidcraft.model.environment;

/**
 * Where a hull temperature sits on the environmental ladder.
 *
 * <p>Nominal and warm are survivable indefinitely. Warning wears vulnerable systems slowly.
 * Strain wears them faster. Damage adds hull energy as well. The temperatures live on
 * {@link EnvironmentTuning}, not in this enum.
 */
public enum ThermalBand {
    /** At or below the warm threshold. */
    NOMINAL,
    /** Above warm, below warning. Displayed, not harmful. */
    WARM,
    /** Prolonged exposure wears systems. */
    WARNING,
    /** Faster system wear. */
    STRAIN,
    /** System wear plus a budgeted hull-energy intent. */
    DAMAGE;

    /**
     * The band for a temperature.
     *
     * @param celsius the temperature
     * @param tuning the thresholds
     * @return the highest band whose threshold the temperature has reached
     */
    public static ThermalBand of(double celsius, EnvironmentTuning tuning) {
        if (celsius >= tuning.damageCelsius()) {
            return DAMAGE;
        }
        if (celsius >= tuning.strainCelsius()) {
            return STRAIN;
        }
        if (celsius >= tuning.warningCelsius()) {
            return WARNING;
        }
        if (celsius >= tuning.warmCelsius()) {
            return WARM;
        }
        return NOMINAL;
    }
}
