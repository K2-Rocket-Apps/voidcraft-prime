package dev.voidcraft.model.lock;

/**
 * How a firing solution's quality becomes a lock, and what it takes to keep one.
 *
 * <p>The three thresholds are ordered rather than independent, and the ordering is the hysteresis:
 * a lock is harder to get than to keep. Without it a target sitting exactly on one threshold would
 * lock and unlock on alternate ticks, which is both unplayable and a free timing oracle on the
 * target's own manoeuvring.
 *
 * <p>{@code acquireThresholdPermille} is deliberately set above what a bare detection can ever
 * produce, so a contact nobody has classified cannot be locked at any range or confidence. That is
 * the same claim Issue #35 made about guidance quality, moved up one level: scanning buys the
 * lock, not merely the accuracy.
 *
 * @param acquireThresholdPermille the quality a tick must reach to make acquisition progress
 * @param holdThresholdPermille the quality at or above which a held lock stays locked, at most the
 *     acquisition threshold
 * @param breakThresholdPermille the quality below which the signal has collapsed outright, at most
 *     the hold threshold
 * @param acquireTicks how many qualifying ticks a lock takes to convert, positive
 * @param progressDecayPermille how much acquisition progress one non-qualifying tick costs,
 *     non-negative
 * @param graceTicks how long a degraded lock survives before it breaks, positive
 * @param reacquireWindowTicks how long a broken lock is retained for a cheaper reacquisition,
 *     positive
 * @param degradedQualityPermille the fraction of its quality a degraded lock delivers to guidance,
 *     0 to 1000
 * @param unlockedCeilingPermille the most guidance quality a ship can get without a lock at all,
 *     0 to 1000
 * @param reacquireProgressPermille how much acquisition progress a retained lock keeps when it
 *     reacquires, 0 to 1000
 * @param maxLocksPerObserver how many locks one seat may hold at once, positive
 */
public record LockTuning(
        int acquireThresholdPermille,
        int holdThresholdPermille,
        int breakThresholdPermille,
        int acquireTicks,
        int progressDecayPermille,
        int graceTicks,
        int reacquireWindowTicks,
        int degradedQualityPermille,
        int unlockedCeilingPermille,
        int reacquireProgressPermille,
        int maxLocksPerObserver) {

    /**
     * The balance this issue ships: a lock costs a second and a half of a classified solution,
     * survives two seconds of interference, and is worth reacquiring for five. A seat holds up to eight
     * at once, its designation and the contacts it tracks (ADR-0106).
     */
    public static final LockTuning DEFAULT =
            new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 8);

    public LockTuning {
        requirePermille(acquireThresholdPermille, "acquireThresholdPermille");
        requirePermille(holdThresholdPermille, "holdThresholdPermille");
        requirePermille(breakThresholdPermille, "breakThresholdPermille");
        requirePermille(degradedQualityPermille, "degradedQualityPermille");
        requirePermille(unlockedCeilingPermille, "unlockedCeilingPermille");
        requirePermille(reacquireProgressPermille, "reacquireProgressPermille");
        if (holdThresholdPermille > acquireThresholdPermille) {
            throw new IllegalArgumentException(
                    "a lock must not be harder to keep than to get");
        }
        if (breakThresholdPermille > holdThresholdPermille) {
            throw new IllegalArgumentException(
                    "a lock must not break above the quality that holds it");
        }
        requirePositive(acquireTicks, "acquireTicks");
        requirePositive(graceTicks, "graceTicks");
        requirePositive(reacquireWindowTicks, "reacquireWindowTicks");
        requirePositive(maxLocksPerObserver, "maxLocksPerObserver");
        if (progressDecayPermille < 0) {
            throw new IllegalArgumentException(
                    "progressDecayPermille must not be negative, got " + progressDecayPermille);
        }
    }

    /**
     * How much acquisition progress one qualifying tick earns.
     *
     * <p>Rounded up, so a lock always converts <em>within</em> {@link #acquireTicks} qualifying
     * ticks rather than in one more when the division does not come out even. Where the division
     * is not exact the step is the smallest one that still makes the budget, so a lock can convert
     * a tick early; rounding down instead would make it convert late, which is the direction that
     * makes a tuned number a lie.
     *
     * @return the per-tick progress step in permille, positive
     */
    public int acquireStepPermille() {
        return (1000 + acquireTicks - 1) / acquireTicks;
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
