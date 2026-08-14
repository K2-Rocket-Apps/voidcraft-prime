package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * Declared capacities of one published network, not an allocated flow.
 *
 * <p>Issue #16 must keep the conservation identity
 * {@code generation + storageDischarge == consumption + storageCharge + unused + isolated}.
 * Topology supplies the left-hand declared capacities and the set of reachable consumers; it does
 * not compute discharge, charge, unused, or isolated energy.
 *
 * @param network the published network
 * @param generationCapacity sum of conducting generator {@link PowerNode#declaredCapacity()}
 * @param storageCapacity sum of conducting storage declared capacity
 * @param consumerDemand sum of conducting consumer declared capacity
 * @param conduitCount conducting conduit nodes
 * @param breakerCount conducting breaker nodes
 * @param nodeCount conducting nodes in the network
 */
public record PowerNetworkAggregates(
        PowerNetworkId network,
        int generationCapacity,
        int storageCapacity,
        int consumerDemand,
        int conduitCount,
        int breakerCount,
        int nodeCount) {

    public PowerNetworkAggregates {
        Objects.requireNonNull(network, "network");
        if (generationCapacity < 0
                || storageCapacity < 0
                || consumerDemand < 0
                || conduitCount < 0
                || breakerCount < 0
                || nodeCount < 0) {
            throw new IllegalArgumentException("aggregates must not be negative");
        }
    }
}
