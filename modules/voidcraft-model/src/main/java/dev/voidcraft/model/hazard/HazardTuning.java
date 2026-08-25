package dev.voidcraft.model.hazard;

/** Server-owned bounds and deterministic decay policy for localized hazards. */
public record HazardTuning(
        int maxActivePerShip,
        int maxIgnitionsPerCommit,
        double decayPerTick,
        double oxygenStarvedDecayPerTick,
        double minimumOxygenFraction,
        double minimumPressurePascals) {

    public HazardTuning {
        if (maxActivePerShip <= 0 || maxIgnitionsPerCommit <= 0) {
            throw new IllegalArgumentException("hazard limits must be positive");
        }
        if (!Double.isFinite(decayPerTick) || !Double.isFinite(oxygenStarvedDecayPerTick)
                || decayPerTick <= 0.0 || decayPerTick >= 1.0
                || oxygenStarvedDecayPerTick <= 0.0 || oxygenStarvedDecayPerTick >= 1.0) {
            throw new IllegalArgumentException("hazard decay values must be in (0, 1)");
        }
        if (!Double.isFinite(minimumOxygenFraction) || minimumOxygenFraction < 0.0
                || minimumOxygenFraction > 1.0 || !Double.isFinite(minimumPressurePascals)
                || minimumPressurePascals < 0.0) {
            throw new IllegalArgumentException("combustion thresholds must be finite and non-negative");
        }
    }

    /** Compatibility constructor for callers that use the default combustion thresholds. */
    public HazardTuning(int maxActivePerShip, int maxIgnitionsPerCommit, double decayPerTick) {
        this(maxActivePerShip, maxIgnitionsPerCommit, decayPerTick, 0.2, 0.12, 20_000.0);
    }

    public static HazardTuning defaults() {
        return new HazardTuning(64, 8, 0.02, 0.2, 0.12, 20_000.0);
    }
}
