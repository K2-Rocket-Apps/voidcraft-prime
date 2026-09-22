package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import java.util.Objects;
import java.util.Set;

/**
 * Server policy and hard budgets for decompression effects, powered bulkheads, and the pressure
 * interlock.
 *
 * <p>{@code pressureInterlockThresholdPascals} is the largest differential a door is rated to open
 * across. It lives here rather than on {@code AirlockTuning} because every door on the ship is
 * interlocked, not only the two that happen to belong to a lock, and because the airlock cycle has
 * to equalise to exactly the number the door will then be judged on — two records holding two
 * copies of it is precisely the drift that would make a lock that never opens.
 *
 * <p>The production value is 5 kPa, about five per cent of an atmosphere. It is high enough that
 * ordinary interior doors between rooms a life-support unit is still balancing are not refused,
 * and far below the 101 kPa a door onto vacuum would be asked to hold.
 */
public record DecompressionTuning(
        double minimumPressureGradientPascals,
        double fullSeverityGradientPascals,
        double effectRadiusMetres,
        double maximumSourceForceNewtons,
        double maximumSourceVelocityChangeMetresPerSecond,
        double maximumAggregateVelocityChangeMetresPerSecond,
        double effectStepSeconds,
        double maximumAreaScale,
        double bulkheadTriggerGradientPascals,
        double pressureInterlockThresholdPascals,
        int bulkheadMotorWatts,
        int maximumSourcesPerShip,
        int maximumCandidatesPerSource,
        int maximumEntityEffectsPerShip,
        int maximumBulkheadActionsPerShip,
        int maximumDamageControlTasksPerShip,
        Set<DecompressionEntityCategory> affectedCategories) {

    public DecompressionTuning {
        requireFiniteNonNegative(minimumPressureGradientPascals, "minimum gradient");
        requireFinitePositive(fullSeverityGradientPascals, "full-severity gradient");
        requireFinitePositive(effectRadiusMetres, "effect radius");
        requireFinitePositive(maximumSourceForceNewtons, "source force");
        requireFinitePositive(maximumSourceVelocityChangeMetresPerSecond, "source velocity cap");
        requireFinitePositive(maximumAggregateVelocityChangeMetresPerSecond, "aggregate velocity cap");
        requireFinitePositive(effectStepSeconds, "effect step");
        requireFinitePositive(maximumAreaScale, "area scale");
        requireFiniteNonNegative(bulkheadTriggerGradientPascals, "bulkhead trigger");
        requireFiniteNonNegative(pressureInterlockThresholdPascals, "interlock threshold");
        if (fullSeverityGradientPascals <= minimumPressureGradientPascals) {
            throw new IllegalArgumentException("full-severity gradient must exceed the minimum");
        }
        if (bulkheadMotorWatts <= 0) {
            throw new IllegalArgumentException("bulkhead motor watts must be positive");
        }
        requirePositive(maximumSourcesPerShip, "source budget");
        requirePositive(maximumCandidatesPerSource, "candidate budget");
        requirePositive(maximumEntityEffectsPerShip, "effect budget");
        requirePositive(maximumBulkheadActionsPerShip, "bulkhead budget");
        requirePositive(maximumDamageControlTasksPerShip, "task budget");
        affectedCategories = Set.copyOf(Objects.requireNonNull(affectedCategories, "categories"));
    }

    /** Conservative production defaults; all values remain constructor-configurable. */
    public static DecompressionTuning defaults() {
        return new DecompressionTuning(
                2_000.0,
                60_000.0,
                8.0,
                1_200.0,
                1.5,
                2.0,
                0.05,
                2.0,
                8_000.0,
                5_000.0,
                12,
                32,
                64,
                128,
                32,
                64,
                Set.of(
                        DecompressionEntityCategory.PLAYER,
                        DecompressionEntityCategory.LIVING,
                        DecompressionEntityCategory.ITEM));
    }

    private static void requireFinitePositive(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive, got " + value);
        }
    }

    private static void requireFiniteNonNegative(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be finite and non-negative, got " + value);
        }
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
