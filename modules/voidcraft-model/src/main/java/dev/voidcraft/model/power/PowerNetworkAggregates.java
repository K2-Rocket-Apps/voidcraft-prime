package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * Declared capacities of one published network, not an allocated flow.
 *
 * <p>Issue #16 keeps the conservation identity
 * {@code generation + storageDischarge == consumption + storageCharge + unused + isolated}
 * on allocated flows. Topology supplies declared capacities and reachable consumers; it does
 * not compute discharge, charge, unused, or isolated energy.
 *
 * @param network the published network
 * @param generationCapacity sum of conducting generator {@link PowerNode#declaredCapacity()}
 * @param storageCapacity sum of conducting storage declared capacity
 * @param consumerDemand sum of conducting consumer declared capacity
 * @param conduitCount conducting conduit nodes
 * @param breakerCount conducting breaker nodes
 * @param nodeCount conducting nodes in the network
 * @param trunkBonusWatts the rating graded trunk cells add above plain conduit (ADR-0174 D7), zero without any
 */
public record PowerNetworkAggregates(
        PowerNetworkId network,
        int generationCapacity,
        int storageCapacity,
        int consumerDemand,
        int conduitCount,
        int breakerCount,
        int nodeCount,
        int trunkBonusWatts) {

    /** Aggregates of a network with no graded trunk, the shape this record had before ADR-0174. */
    public PowerNetworkAggregates(PowerNetworkId network, int generationCapacity, int storageCapacity,
            int consumerDemand, int conduitCount, int breakerCount, int nodeCount) {
        this(network, generationCapacity, storageCapacity, consumerDemand, conduitCount, breakerCount, nodeCount, 0);
    }

    public PowerNetworkAggregates {
        Objects.requireNonNull(network, "network");
        if (generationCapacity < 0
                || storageCapacity < 0
                || consumerDemand < 0
                || conduitCount < 0
                || breakerCount < 0
                || nodeCount < 0
                || trunkBonusWatts < 0) {
            throw new IllegalArgumentException("aggregates must not be negative");
        }
    }
}
