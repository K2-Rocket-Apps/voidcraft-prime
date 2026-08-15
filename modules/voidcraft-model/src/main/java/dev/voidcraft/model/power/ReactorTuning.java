package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * Complete Issue #17 balance configuration: two reactor profiles plus the overload rules.
 *
 * <p>ADR-0017 D1 keeps reactor classes as data: a generator whose declared capacity reaches
 * {@link #warpCoreThresholdWatts()} uses the warp-core profile, anything smaller the auxiliary
 * profile. Network carrying ratings are uniform per conduit and breaker until per-block content
 * exists. Nothing in this record is an architectural contract; tests construct custom tunings to
 * exercise thresholds quickly.
 *
 * @param auxiliary profile for small generators
 * @param warpCore profile for large generators
 * @param warpCoreThresholdWatts declared capacity at which the warp-core profile applies
 * @param conduitRatingWatts carrying capacity each conducting conduit adds to its network
 * @param breakerRatingWatts carrying capacity each conducting breaker adds to its network
 * @param stressDecayPerTick stress removed per tick while a network is at or under its rating
 * @param breakerTripStress stress at which a breaker is queued to trip
 * @param cascadeTripBudgetPerTick most breaker trips one ship commits in one tick
 * @param unprotectedOverloadTicksToDamage consecutive overloaded ticks before an unprotected
 *     network's conduit takes damage
 * @param overloadHealthDamage component health an overload damage event removes
 */
public record ReactorTuning(
        ReactorProfile auxiliary,
        ReactorProfile warpCore,
        int warpCoreThresholdWatts,
        int conduitRatingWatts,
        int breakerRatingWatts,
        int stressDecayPerTick,
        int breakerTripStress,
        int cascadeTripBudgetPerTick,
        int unprotectedOverloadTicksToDamage,
        int overloadHealthDamage) {

    public ReactorTuning {
        Objects.requireNonNull(auxiliary, "auxiliary");
        Objects.requireNonNull(warpCore, "warpCore");
        if (warpCoreThresholdWatts < 0) {
            throw new IllegalArgumentException(
                    "warp core threshold must not be negative, got " + warpCoreThresholdWatts);
        }
        if (conduitRatingWatts < 0 || breakerRatingWatts < 0) {
            throw new IllegalArgumentException("carrying ratings must not be negative");
        }
        if (stressDecayPerTick < 0 || breakerTripStress <= 0) {
            throw new IllegalArgumentException("stress rule constants must be positive");
        }
        if (cascadeTripBudgetPerTick <= 0) {
            throw new IllegalArgumentException(
                    "cascade budget must be positive, got " + cascadeTripBudgetPerTick);
        }
        if (unprotectedOverloadTicksToDamage <= 0 || overloadHealthDamage <= 0) {
            throw new IllegalArgumentException("unprotected damage constants must be positive");
        }
    }

    /** The shipped default balance. Tests may build stricter tunings. */
    public static ReactorTuning defaults() {
        ReactorProfile auxiliary = new ReactorProfile(
                8, 16, 50, 1, 100, 1, 24, 2, 1_000, 2, 5, 200, 250,
                300, 600, 900, true, 40, 16, 5);
        ReactorProfile warpCore = new ReactorProfile(
                32, 64, 75, 4, 150, 2, 400, 8, 8_000, 8, 20, 1_500, 2_000,
                2_500, 5_000, 7_500, true, 100, 64, 5);
        return new ReactorTuning(auxiliary, warpCore, 512, 32, 64, 250, 1_000, 4, 8, 10);
    }

    /**
     * The profile a generator of the given declared capacity uses.
     *
     * @param declaredCapacityWatts the node's declared capacity
     * @return warp-core at or above the threshold, auxiliary below
     */
    public ReactorProfile profileFor(int declaredCapacityWatts) {
        return declaredCapacityWatts >= warpCoreThresholdWatts ? warpCore : auxiliary;
    }
}
