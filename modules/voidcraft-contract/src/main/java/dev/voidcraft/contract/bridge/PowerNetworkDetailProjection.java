package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.power.PowerNetworkId;
import java.util.Objects;

/**
 * One network's load-versus-rating detail, as an Engineering-permitted crew member sees it.
 *
 * @param network the network's session-local identity
 * @param loadWatts current load
 * @param ratingWatts the trunk's carrying rating
 * @param evaluated whether this network has a trunk to evaluate against
 * @param overloaded whether load exceeds rating
 * @param maxBreakerStress the highest per-mille stress among the network's breakers
 */
public record PowerNetworkDetailProjection(
        PowerNetworkId network,
        int loadWatts,
        int ratingWatts,
        boolean evaluated,
        boolean overloaded,
        int maxBreakerStress) {

    public PowerNetworkDetailProjection {
        Objects.requireNonNull(network, "network");
        if (loadWatts < 0 || ratingWatts < 0 || maxBreakerStress < 0) {
            throw new IllegalArgumentException("network detail terms must not be negative");
        }
        if (overloaded && !evaluated) {
            throw new IllegalArgumentException("an exempt network cannot be overloaded");
        }
    }
}
