package dev.voidcraft.model.hazard;

/** Server-owned bounds and deterministic decay policy for localized hazards. */
public record HazardTuning(int maxActivePerShip, int maxIgnitionsPerCommit, double decayPerTick) {

    public HazardTuning {
        if (maxActivePerShip <= 0 || maxIgnitionsPerCommit <= 0) {
            throw new IllegalArgumentException("hazard limits must be positive");
        }
        if (!Double.isFinite(decayPerTick) || decayPerTick <= 0.0 || decayPerTick >= 1.0) {
            throw new IllegalArgumentException("decay per tick must be in (0, 1)");
        }
    }

    public static HazardTuning defaults() {
        return new HazardTuning(64, 8, 0.02);
    }
}
