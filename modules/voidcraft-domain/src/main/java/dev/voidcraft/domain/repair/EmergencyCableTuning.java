package dev.voidcraft.domain.repair;

/**
 * Bounded duration, expiry-work, and overload policy for temporary emergency cabling.
 *
 * @param durationTicks how long one placement lasts before it expires
 * @param maxCablesPerShip retained cables one ship may carry
 * @param maxCablesServer retained cables this server may carry across every ship
 * @param maxExpiryCommitsPerTick removal plans committed in one P8 pass
 * @param overloadTicksToFailure consecutive ticks a cable may be asked for more than its rating
 *     before it burns out; the risk half of a capacity-limited temporary path
 */
public record EmergencyCableTuning(
        int durationTicks,
        int maxCablesPerShip,
        int maxCablesServer,
        int maxExpiryCommitsPerTick,
        int overloadTicksToFailure) {

    /** Consecutive overloaded ticks a cable survives when no policy says otherwise. */
    public static final int DEFAULT_OVERLOAD_TICKS_TO_FAILURE = 100;

    public EmergencyCableTuning {
        if (durationTicks <= 0 || maxCablesPerShip <= 0 || maxCablesServer <= 0
                || maxExpiryCommitsPerTick <= 0 || overloadTicksToFailure <= 0) {
            throw new IllegalArgumentException("emergency cable tuning bounds must be positive");
        }
    }

    /**
     * Tuning with the default overload budget.
     *
     * @param durationTicks how long one placement lasts
     * @param maxCablesPerShip retained cables one ship may carry
     * @param maxCablesServer retained cables this server may carry
     * @param maxExpiryCommitsPerTick removal plans committed in one P8 pass
     */
    public EmergencyCableTuning(
            int durationTicks,
            int maxCablesPerShip,
            int maxCablesServer,
            int maxExpiryCommitsPerTick) {
        this(
                durationTicks,
                maxCablesPerShip,
                maxCablesServer,
                maxExpiryCommitsPerTick,
                DEFAULT_OVERLOAD_TICKS_TO_FAILURE);
    }

    public static EmergencyCableTuning defaults() {
        return new EmergencyCableTuning(1_200, 64, 512, 16);
    }
}
