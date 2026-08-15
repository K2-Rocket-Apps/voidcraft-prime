package dev.voidcraft.model.power;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * Topology-published facts about one power node that P5 needs to allocate.
 *
 * <p>This is not an allocated flow. Role and declared capacity come from the physical component;
 * the cell lets attached loads (actuators) join a network by face adjacency without walking the
 * live graph. Isolated nodes are included so their demand can be counted as isolated energy.
 *
 * @param role generation, storage, consumer, conduit, or breaker
 * @param declaredCapacity watts of generation or demand, or watt-ticks of storage capacity
 * @param cell ship-local placement
 */
public record PowerNodeContribution(PowerNodeRole role, int declaredCapacity, BlockCell cell) {

    public PowerNodeContribution {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(cell, "cell");
        if (declaredCapacity < 0) {
            throw new IllegalArgumentException(
                    "declared capacity must not be negative, got " + declaredCapacity);
        }
    }
}
