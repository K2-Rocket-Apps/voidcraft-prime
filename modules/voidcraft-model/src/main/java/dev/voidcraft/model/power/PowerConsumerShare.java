package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * One consumer's demanded and served watts for one tick.
 *
 * @param demand demanded watts this tick, including transients
 * @param served watts actually allocated, in {@code [0, demand]}
 * @param priority the band used to order this consumer
 * @param reason why {@code served} is less than {@code demand}, or {@link PowerShedReason#NONE}
 */
public record PowerConsumerShare(
        int demand, int served, PowerPriority priority, PowerShedReason reason) {

    public PowerConsumerShare {
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(reason, "reason");
        if (demand < 0 || served < 0) {
            throw new IllegalArgumentException("share watts must not be negative");
        }
        if (served > demand) {
            throw new IllegalArgumentException(
                    "served " + served + " exceeds demand " + demand);
        }
        if (served < demand && reason == PowerShedReason.NONE) {
            throw new IllegalArgumentException("an underserved load must name a shed reason");
        }
        if (served == demand && demand > 0 && reason != PowerShedReason.NONE) {
            throw new IllegalArgumentException("a fully served load cannot be shed");
        }
    }

    /**
     * The fraction of demanded watts that were served, or {@code 1.0} when demand is zero.
     *
     * @return a value in {@code [0, 1]}
     */
    public double fraction() {
        if (demand == 0) {
            return 1.0;
        }
        return served / (double) demand;
    }
}
