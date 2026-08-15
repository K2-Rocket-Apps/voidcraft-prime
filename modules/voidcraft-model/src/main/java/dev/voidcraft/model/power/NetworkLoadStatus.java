package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * One published network's carrying picture this tick.
 *
 * <p>{@code loadWatts} is {@code consumption + storageCharge} — the watts the trunk actually
 * moved. A network with no conduits and no breakers is direct-wired and exempt
 * ({@code evaluated == false}); it reports a zero rating without being overloaded
 * (ADR-0017 D5).
 *
 * @param network the published network
 * @param loadWatts watts the network carried this tick
 * @param ratingWatts the network's carrying rating
 * @param evaluated whether overload rules apply to this network
 * @param overloaded whether load exceeded the rating this tick
 * @param maxBreakerStress the highest stress on any breaker in the network
 */
public record NetworkLoadStatus(
        PowerNetworkId network,
        int loadWatts,
        int ratingWatts,
        boolean evaluated,
        boolean overloaded,
        int maxBreakerStress) {

    public NetworkLoadStatus {
        Objects.requireNonNull(network, "network");
        if (loadWatts < 0 || ratingWatts < 0 || maxBreakerStress < 0) {
            throw new IllegalArgumentException("load status terms must not be negative");
        }
        if (overloaded && !evaluated) {
            throw new IllegalArgumentException("an exempt network cannot be overloaded");
        }
    }
}
