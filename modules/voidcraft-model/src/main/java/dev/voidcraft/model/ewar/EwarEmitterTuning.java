package dev.voidcraft.model.ewar;

/**
 * How one electronic-warfare emitter type is configured.
 *
 * <p>The tuning lives beside the type rather than inside the saved extension, so retuning jammers
 * is a catalog edit rather than a migration over every emitter anybody has ever built. That is the
 * same split {@code SensorArrayTuning} uses and for the same reason.
 *
 * <p>{@code coolingPerTick} must be set against the emitter's <em>hottest</em> mode rather than its
 * nominal one. An emitter whose duty cycle does not close switches itself off permanently the first
 * time a crew uses it properly, and that reads as a balance choice rather than as the tuning defect
 * it is. {@code EwarMathTest} asserts the duty cycle closes for every mode of every shipped type.
 *
 * @param baseRangeMetres the reach at which strength falls to nothing, positive
 * @param baseArcDegrees the full cone width the emitter covers, 1 to 360
 * @param baseStrengthPermille the strength at zero range on the boresight, 0 to 1000
 * @param edgeStrengthPermille the fraction of strength surviving at the arc's edge, 0 to 1000
 * @param heatPerTick the heat one tick of emission makes at nominal, non-negative
 * @param coolingPerTick the heat shed per tick, positive
 * @param heatLimit the heat at which the emitter shuts down, positive
 * @param powerDrawWatts the continuous draw while emitting, non-negative
 * @param minimumHealthPermille the health below which the emitter cannot emit, 0 to 1000
 */
public record EwarEmitterTuning(
        int baseRangeMetres,
        int baseArcDegrees,
        int baseStrengthPermille,
        int edgeStrengthPermille,
        int heatPerTick,
        int coolingPerTick,
        int heatLimit,
        int powerDrawWatts,
        int minimumHealthPermille) {

    public EwarEmitterTuning {
        if (baseRangeMetres < 1) {
            throw new IllegalArgumentException(
                    "baseRangeMetres must be positive, got " + baseRangeMetres);
        }
        if (baseArcDegrees < 1 || baseArcDegrees > 360) {
            throw new IllegalArgumentException(
                    "baseArcDegrees must be 1..360, got " + baseArcDegrees);
        }
        requirePermille(baseStrengthPermille, "baseStrengthPermille");
        requirePermille(edgeStrengthPermille, "edgeStrengthPermille");
        requirePermille(minimumHealthPermille, "minimumHealthPermille");
        if (edgeStrengthPermille > baseStrengthPermille) {
            throw new IllegalArgumentException(
                    "an emitter must not be stronger at its arc edge than on its boresight");
        }
        if (heatPerTick < 0) {
            throw new IllegalArgumentException("heatPerTick must not be negative, got " + heatPerTick);
        }
        if (coolingPerTick < 1) {
            throw new IllegalArgumentException(
                    "coolingPerTick must be positive, got " + coolingPerTick);
        }
        if (heatLimit < 1) {
            throw new IllegalArgumentException("heatLimit must be positive, got " + heatLimit);
        }
        if (powerDrawWatts < 0) {
            throw new IllegalArgumentException(
                    "powerDrawWatts must not be negative, got " + powerDrawWatts);
        }
    }

    /**
     * The reach this emitter has in a given mode.
     *
     * @param mode the commanded mode
     * @return the effective range in metres, non-negative
     */
    public int rangeMetresIn(EwarMode mode) {
        return (int) ((long) baseRangeMetres * mode.rangeMultiplierPermille() / 1000L);
    }

    /**
     * The cone this emitter covers in a given mode, capped at a full sphere.
     *
     * @param mode the commanded mode
     * @return the effective arc in degrees, 0 to 360
     */
    public int arcDegreesIn(EwarMode mode) {
        long arc = (long) baseArcDegrees * mode.arcMultiplierPermille() / 1000L;
        return (int) Math.max(0L, Math.min(360L, arc));
    }

    /**
     * The heat one tick of emission makes in a given mode.
     *
     * @param mode the commanded mode
     * @return the heat, non-negative
     */
    public int heatPerTickIn(EwarMode mode) {
        return (int) ((long) heatPerTick * mode.heatMultiplierPermille() / 1000L);
    }

    /**
     * Whether this emitter can run in a mode indefinitely without shutting itself down.
     *
     * @param mode the commanded mode
     * @return true when cooling keeps up with the mode's heat
     */
    public boolean sustainable(EwarMode mode) {
        return heatPerTickIn(mode) <= coolingPerTick;
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
