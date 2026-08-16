package dev.voidcraft.model.damage;

/**
 * Per-tick admission counters for the damage pipeline.
 *
 * @param admitted how many plans were admitted this tick
 * @param unitsUsed mutation units consumed this tick
 * @param deferred how many later plans were refused as {@code BUDGET_DEFERRED}
 * @param rateLimited how many hits were refused as {@code RATE_LIMITED}
 * @param truncated how many resolved plans stopped early at the maximum-single-plan ceiling
 * @param serverDeferred how many plans were refused because the server-wide tick total was spent
 * @param firstPlanAdmitted whether the tick's first plan was admitted, including over budget
 */
public record DamageQueueMetrics(
        int admitted,
        int unitsUsed,
        int deferred,
        int rateLimited,
        int truncated,
        int serverDeferred,
        boolean firstPlanAdmitted) {

    public DamageQueueMetrics {
        if (admitted < 0 || unitsUsed < 0 || deferred < 0 || rateLimited < 0
                || truncated < 0 || serverDeferred < 0) {
            throw new IllegalArgumentException("queue metrics must not be negative");
        }
    }

    public static DamageQueueMetrics empty() {
        return new DamageQueueMetrics(0, 0, 0, 0, 0, 0, false);
    }
}
