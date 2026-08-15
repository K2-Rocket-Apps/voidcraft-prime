package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * Allocated watts for one published network in one tick.
 *
 * <p>The conservation identity is exact integer arithmetic:
 * {@code generation + storageDischarge == consumption + storageCharge + unused + isolated}.
 * Topology declared capacities bound generation and storage; they are not this flow.
 *
 * @param network the published network
 * @param generation generator output this tick, at most declared generation
 * @param storageDischarge energy leaving storage this tick
 * @param consumption served consumer and attached-load demand
 * @param storageCharge energy entering storage this tick
 * @param unused generation that was neither consumed nor stored
 * @param isolated demand on this network that could not be reached; zero for a conducting net
 */
public record PowerNetworkFlow(
        PowerNetworkId network,
        int generation,
        int storageDischarge,
        int consumption,
        int storageCharge,
        int unused,
        int isolated) {

    public PowerNetworkFlow {
        Objects.requireNonNull(network, "network");
        if (generation < 0
                || storageDischarge < 0
                || consumption < 0
                || storageCharge < 0
                || unused < 0
                || isolated < 0) {
            throw new IllegalArgumentException("flow terms must not be negative");
        }
        if (isolated != 0) {
            throw new IllegalArgumentException(
                    "a conducting network cannot carry isolated demand, got " + isolated);
        }
    }

    /**
     * Whether this flow satisfies ADR-0012 D6's conservation identity.
     *
     * @return true when both sides are equal
     */
    public boolean conserves() {
        return Math.addExact(generation, storageDischarge)
                == Math.addExact(
                        Math.addExact(consumption, storageCharge),
                        Math.addExact(unused, isolated));
    }
}
