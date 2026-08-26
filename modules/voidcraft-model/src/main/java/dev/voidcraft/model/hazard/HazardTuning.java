package dev.voidcraft.model.hazard;

/** Server-owned bounds and deterministic decay policy for localized hazards. */
public record HazardTuning(
        int maxActivePerShip,
        int maxIgnitionsPerCommit,
        double decayPerTick,
        double oxygenStarvedDecayPerTick,
        double minimumOxygenFraction,
        double minimumPressurePascals,
        int maximumSpreadsPerTick,
        double spreadIgnitionSeverity,
        double minimumSpreadSeverity,
        int maximumComponentDamagesPerTick) {

    public static final int MAX_PERSISTED_HAZARDS = 64;

    public HazardTuning {
        if (maxActivePerShip <= 0 || maxActivePerShip > MAX_PERSISTED_HAZARDS
                || maxIgnitionsPerCommit <= 0) {
            throw new IllegalArgumentException("hazard limits must be positive and persistable");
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
        if (maximumSpreadsPerTick < 0 || !Double.isFinite(spreadIgnitionSeverity)
                || !Double.isFinite(minimumSpreadSeverity) || spreadIgnitionSeverity <= 0.0
                || spreadIgnitionSeverity > 1.0 || minimumSpreadSeverity <= 0.0
                || minimumSpreadSeverity > 1.0) {
            throw new IllegalArgumentException("spread limits and severities are invalid");
        }
        if (maximumComponentDamagesPerTick < 0) {
            throw new IllegalArgumentException("maximum component damages must be non-negative");
        }
    }

    /** Compatibility constructor for callers that use the default combustion thresholds. */
    public HazardTuning(int maxActivePerShip, int maxIgnitionsPerCommit, double decayPerTick) {
        this(maxActivePerShip, maxIgnitionsPerCommit, decayPerTick, 0.2, 0.12, 20_000.0, 4, 0.25, 0.6, 16);
    }

    /** Compatibility constructor for custom atmosphere thresholds with default spread limits. */
    public HazardTuning(
            int maxActivePerShip,
            int maxIgnitionsPerCommit,
            double decayPerTick,
            double oxygenStarvedDecayPerTick,
            double minimumOxygenFraction,
            double minimumPressurePascals) {
        this(
                maxActivePerShip,
                maxIgnitionsPerCommit,
                decayPerTick,
                oxygenStarvedDecayPerTick,
                minimumOxygenFraction,
                minimumPressurePascals,
                4,
                0.25,
                0.6,
                16);
    }

    /** Compatibility constructor for explicit spread settings with the standard damage budget. */
    public HazardTuning(
            int maxActivePerShip,
            int maxIgnitionsPerCommit,
            double decayPerTick,
            double oxygenStarvedDecayPerTick,
            double minimumOxygenFraction,
            double minimumPressurePascals,
            int maximumSpreadsPerTick,
            double spreadIgnitionSeverity,
            double minimumSpreadSeverity) {
        this(
                maxActivePerShip,
                maxIgnitionsPerCommit,
                decayPerTick,
                oxygenStarvedDecayPerTick,
                minimumOxygenFraction,
                minimumPressurePascals,
                maximumSpreadsPerTick,
                spreadIgnitionSeverity,
                minimumSpreadSeverity,
                16);
    }

    public static HazardTuning defaults() {
        return new HazardTuning(64, 8, 0.02, 0.2, 0.12, 20_000.0, 4, 0.25, 0.6, 16);
    }
}
