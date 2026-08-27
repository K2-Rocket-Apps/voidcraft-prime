package dev.voidcraft.domain.repair;

/** Bounded duration and expiry-work policy for temporary emergency cabling. */
public record EmergencyCableTuning(
        int durationTicks,
        int maxCablesPerShip,
        int maxCablesServer,
        int maxExpiryCommitsPerTick) {

    public EmergencyCableTuning {
        if (durationTicks <= 0 || maxCablesPerShip <= 0 || maxCablesServer <= 0
                || maxExpiryCommitsPerTick <= 0) {
            throw new IllegalArgumentException("emergency cable tuning bounds must be positive");
        }
    }

    public static EmergencyCableTuning defaults() {
        return new EmergencyCableTuning(1_200, 64, 512, 16);
    }
}
