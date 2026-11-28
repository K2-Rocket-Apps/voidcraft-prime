package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * Complete Issue #17 balance configuration: two reactor profiles plus the overload rules, and
 * since Issue #271 one profile each for the light and capital reactor classes.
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
 * @param lightCore profile a {@link ComponentGrade#LIGHT} generator runs, whatever it declares
 *     (Issue #271)
 * @param capitalCore profile a {@link ComponentGrade#CAPITAL} generator runs, whatever it declares
 *     (Issue #271)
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
        int overloadHealthDamage,
        ReactorProfile lightCore,
        ReactorProfile capitalCore) {

    public ReactorTuning {
        Objects.requireNonNull(auxiliary, "auxiliary");
        Objects.requireNonNull(warpCore, "warpCore");
        Objects.requireNonNull(lightCore, "lightCore");
        Objects.requireNonNull(capitalCore, "capitalCore");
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

    /**
     * A tuning with the shipped light and capital core profiles, the shape every tuning had before
     * Issue #271. Tests that build a stricter standard balance keep building it this way.
     */
    public ReactorTuning(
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
        this(auxiliary, warpCore, warpCoreThresholdWatts, conduitRatingWatts, breakerRatingWatts,
                stressDecayPerTick, breakerTripStress, cascadeTripBudgetPerTick,
                unprotectedOverloadTicksToDamage, overloadHealthDamage, lightCoreDefaults(),
                capitalCoreDefaults());
    }

    /** The supercapital core's profile, one instance, as every class's profile is (ADR-0174). */
    public static final ReactorProfile SUPERCAPITAL_CORE = supercapitalCoreDefaults();

    /** The strategic core's profile, one instance (ADR-0174). */
    public static final ReactorProfile STRATEGIC_CORE = strategicCoreDefaults();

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
     * The light reactor core's profile (Issue #271).
     *
     * <p>Sized so the core's whole declared output is coolable: at 384 W and 50 heat per hundred
     * watts it makes 192 heat, plus 2 idle, against 240 removed per tick with coolant and cooling
     * intact — 46 per tick of margin, so a light core run flat out holds zero heat and never
     * reaches warning, and the coolant loop never boils. That is Issue #241 closed for the light
     * class; the standard warp-core profile below is untouched and still cannot shed its declared
     * output. {@code ReactorClassCoolingTest} proves the margin from these numbers.
     *
     * @return the profile
     */
    public static ReactorProfile lightCoreDefaults() {
        return new ReactorProfile(
                16, 32, 50, 2, 100, 1, 240, 4, 2_000, 4, 10, 400, 500,
                600, 1_200, 1_800, true, 60, 32, 5);
    }

    /**
     * The capital reactor core's profile (Issue #271).
     *
     * <p>Like the light core, coolable at 100%: 4,096 W at 50 heat per hundred watts is 2,048
     * heat, plus 8 idle, against 2,400 removed per tick. It ramps four times as fast as a warp
     * core, carries four times the coolant, and its thresholds sit four times higher, so a scram
     * banks proportionally more decay heat into a loop sized for it.
     *
     * @return the profile
     */
    public static ReactorProfile capitalCoreDefaults() {
        return new ReactorProfile(
                128, 256, 50, 8, 150, 4, 2_400, 16, 32_000, 32, 40, 6_000, 8_000,
                10_000, 20_000, 30_000, true, 200, 256, 5);
    }

    /**
     * The supercapital reactor core's profile (ADR-0174).
     *
     * <p>Unlike the light and capital cores, it is <b>not</b> coolable flat out: 16,384 W at 50 heat per
     * hundred watts is 8,192 heat, plus 24 idle, against 7,400 removed per tick, so its continuous line is
     * about 90% of its declared output. Above that line it gains 816 heat a tick at 100%, reaching WARNING
     * (600,000) after about 735 ticks: a sprint of some 37 seconds, after which its coolant boils and the
     * crew must flush, derate or scram. {@code ReactorClassCoolingTest} holds both halves.
     *
     * @return the profile
     */
    public static ReactorProfile supercapitalCoreDefaults() {
        return new ReactorProfile(
                384, 768, 50, 24, 150, 12, 7_400, 48, 96_000, 96, 120, 120_000, 24_000,
                600_000, 900_000, 1_200_000, true, 300, 600, 5);
    }

    /**
     * The strategic reactor core's profile (ADR-0174).
     *
     * <p>Coolable continuously at about 80% of its 65,536 W: 32,768 heat plus 64 idle at 100% against
     * 26,300 removed per tick, a net 6,532 a tick that reaches WARNING (4,800,000) after about 735 ticks.
     * It ramps at 1,024 W a tick, so it takes 64 ticks to come to full output, and restarts in 400.
     *
     * @return the profile
     */
    public static ReactorProfile strategicCoreDefaults() {
        return new ReactorProfile(
                1_024, 2_048, 50, 64, 150, 32, 26_300, 128, 256_000, 256, 320, 960_000, 64_000,
                4_800_000, 7_200_000, 9_600_000, true, 400, 2_048, 5);
    }

    /**
     * The profile a standard generator of the given declared capacity uses.
     *
     * @param declaredCapacityWatts the node's declared capacity
     * @return warp-core at or above the threshold, auxiliary below
     */
    public ReactorProfile profileFor(int declaredCapacityWatts) {
        return declaredCapacityWatts >= warpCoreThresholdWatts ? warpCore : auxiliary;
    }

    /**
     * The profile a generator of this class uses.
     *
     * <p>A light or capital core runs its own class's profile whatever it declares; a standard
     * generator keeps ADR-0017 D1's threshold rule exactly, so every generator that predates
     * classes runs the profile it always ran.
     *
     * @param declaredCapacityWatts the node's declared capacity
     * @param grade the generator component's class
     * @return the profile
     */
    public ReactorProfile profileFor(int declaredCapacityWatts, ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case STANDARD -> profileFor(declaredCapacityWatts);
            case LIGHT -> lightCore;
            case CAPITAL -> capitalCore;
            case SUPERCAPITAL -> SUPERCAPITAL_CORE;
            case STRATEGIC -> STRATEGIC_CORE;
        };
    }
}
