package dev.voidcraft.model.environment;

/**
 * What one harm interval does to a ship while she holds a thermal band.
 *
 * <p>The integrator names the intent. The server applies it through the component registry and,
 * for hull energy, the existing damage budget. A nominal or warm band names no harm.
 *
 * @param intervalTicks how often the intent may be applied; zero when there is no harm
 * @param strikes how many components one interval may touch
 * @param healthEach health removed from each struck component
 * @param hullEnergy damage-pipeline energy for the interval; zero when the hull is not struck
 */
public record ThermalHarm(int intervalTicks, int strikes, int healthEach, int hullEnergy) {

    /** No harm. */
    public static final ThermalHarm NONE = new ThermalHarm(0, 0, 0, 0);

    public ThermalHarm {
        if (intervalTicks < 0 || strikes < 0 || healthEach < 0 || hullEnergy < 0) {
            throw new IllegalArgumentException("harm fields must not be negative");
        }
    }

    /**
     * Whether this interval should change the ship.
     *
     * @return true when there is health or hull energy to apply
     */
    public boolean active() {
        return intervalTicks > 0 && ((strikes > 0 && healthEach > 0) || hullEnergy > 0);
    }

    /**
     * The intent for a hull band.
     *
     * @param band the hull band
     * @param tuning where the rates live
     * @return the harm, or {@link #NONE}
     */
    public static ThermalHarm forBand(ThermalBand band, EnvironmentTuning tuning) {
        return switch (band) {
            case WARNING -> new ThermalHarm(tuning.warningIntervalTicks(), 1, tuning.warningHealth(), 0);
            case STRAIN -> new ThermalHarm(tuning.strainIntervalTicks(), 1, tuning.strainHealth(), 0);
            case DAMAGE -> new ThermalHarm(
                    tuning.damageIntervalTicks(),
                    tuning.strikesPerInterval(),
                    tuning.damageHealth(),
                    tuning.hullEnergy());
            case NOMINAL, WARM -> NONE;
        };
    }
}
