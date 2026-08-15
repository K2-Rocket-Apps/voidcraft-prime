package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * Pure Issue #17 overload math: the documented rating and stress-integration rules.
 *
 * <p>ADR-0017 D5: a network's carrying rating is uniform per conducting conduit and breaker;
 * load beyond the rating integrates stress by the overload per-mille per tick, and load at or
 * under it decays stress. Stress integration is what makes transients survivable — a short spike
 * never reaches the trip threshold — while a sustained fault trips deterministically.
 */
public final class OverloadMath {

    private OverloadMath() {
    }

    /**
     * The carrying rating of one published network.
     *
     * @param conduitCount conducting conduit nodes in the network
     * @param breakerCount conducting breaker nodes in the network
     * @param tuning the balance constants
     * @return watts the network carries without stress
     */
    public static int networkRating(int conduitCount, int breakerCount, ReactorTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (conduitCount < 0 || breakerCount < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
        return Math.addExact(
                Math.multiplyExact(conduitCount, tuning.conduitRatingWatts()),
                Math.multiplyExact(breakerCount, tuning.breakerRatingWatts()));
    }

    /**
     * Whether overload applies to a network at all. A network with no conduits and no breakers
     * is direct-wired — there is no trunk to overload (ADR-0017 D5).
     *
     * @param conduitCount conducting conduit nodes in the network
     * @param breakerCount conducting breaker nodes in the network
     * @return true when the network has a trunk
     */
    public static boolean overloadEvaluated(int conduitCount, int breakerCount) {
        return conduitCount > 0 || breakerCount > 0;
    }

    /**
     * Advances one protective device's stress by one tick.
     *
     * @param stress the accumulated stress
     * @param loadWatts the network's {@code consumption + storageCharge}
     * @param ratingWatts the network's carrying rating
     * @param tuning the balance constants
     * @return the next stress, never negative
     */
    public static int stepStress(int stress, int loadWatts, int ratingWatts, ReactorTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (stress < 0 || loadWatts < 0 || ratingWatts < 0) {
            throw new IllegalArgumentException("stress inputs must not be negative");
        }
        if (loadWatts > ratingWatts) {
            if (ratingWatts == 0) {
                return Math.addExact(stress, tuning.breakerTripStress());
            }
            long overloadPermille = (long) loadWatts * 1000L / ratingWatts - 1000L;
            return Math.toIntExact(stress + overloadPermille);
        }
        return Math.max(0, stress - tuning.stressDecayPerTick());
    }
}
