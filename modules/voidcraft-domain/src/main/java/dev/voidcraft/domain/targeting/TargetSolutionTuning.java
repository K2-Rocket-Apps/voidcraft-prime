package dev.voidcraft.domain.targeting;

/**
 * How a crew's knowledge of a contact becomes a weapon's lock quality.
 *
 * <p>Each tier earns a ceiling rather than a bonus, so no amount of confidence in a bare detection
 * produces a firing solution as good as a classified one. That ordering is the gameplay claim this
 * issue makes: scanning is what buys accuracy, and a ship that shoots at things it has not looked
 * at shoots badly.
 *
 * @param basicCeilingPermille the most quality a bare detection can produce, 0 to 1000
 * @param betterCeilingPermille the most a classification can produce, at least the basic ceiling
 * @param deepCeilingPermille the most an analysis can produce, at least the classification ceiling
 * @param freshnessDecayPerTick how much quality one tick of age costs, non-negative
 * @param stalenessPenaltyPermille the fraction of quality that survives a stale subsystem, 0 to 1000
 */
public record TargetSolutionTuning(
        int basicCeilingPermille,
        int betterCeilingPermille,
        int deepCeilingPermille,
        int freshnessDecayPerTick,
        int stalenessPenaltyPermille) {

    /** The balance this issue ships. */
    public static final TargetSolutionTuning DEFAULT =
            new TargetSolutionTuning(400, 750, 1000, 8, 500);

    public TargetSolutionTuning {
        requirePermille(basicCeilingPermille, "basicCeilingPermille");
        requirePermille(betterCeilingPermille, "betterCeilingPermille");
        requirePermille(deepCeilingPermille, "deepCeilingPermille");
        requirePermille(stalenessPenaltyPermille, "stalenessPenaltyPermille");
        if (betterCeilingPermille < basicCeilingPermille) {
            throw new IllegalArgumentException(
                    "a classification cannot be worth less than a detection");
        }
        if (deepCeilingPermille < betterCeilingPermille) {
            throw new IllegalArgumentException(
                    "an analysis cannot be worth less than a classification");
        }
        if (freshnessDecayPerTick < 0) {
            throw new IllegalArgumentException(
                    "freshness decay must not be negative, got " + freshnessDecayPerTick);
        }
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
