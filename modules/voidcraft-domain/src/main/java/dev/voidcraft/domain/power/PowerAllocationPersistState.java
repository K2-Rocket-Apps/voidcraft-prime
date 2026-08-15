package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One ship's durable allocation configuration: stored watt-ticks and non-default priorities.
 *
 * <p>Derived flows are not persisted; P5 recomputes them from the published view and this state.
 *
 * @param ship the ship
 * @param storedEnergy post-tick stored watt-ticks, keyed by storage node
 * @param priorities consumer bands other than the type default
 */
public record PowerAllocationPersistState(
        ShipKey ship,
        Map<PowerNodeId, Integer> storedEnergy,
        Map<PowerNodeId, PowerPriority> priorities) {

    public PowerAllocationPersistState {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(storedEnergy, "storedEnergy");
        Objects.requireNonNull(priorities, "priorities");
        Map<PowerNodeId, Integer> copiedStored = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, Integer> entry : storedEnergy.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "stored node");
            if (entry.getValue() == null || entry.getValue() < 0) {
                throw new IllegalArgumentException("stored energy must not be negative");
            }
            copiedStored.put(entry.getKey(), entry.getValue());
        }
        storedEnergy = Map.copyOf(copiedStored);
        Map<PowerNodeId, PowerPriority> copiedPriorities = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, PowerPriority> entry : priorities.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "priority node");
            Objects.requireNonNull(entry.getValue(), "priority");
            copiedPriorities.put(entry.getKey(), entry.getValue());
        }
        priorities = Map.copyOf(copiedPriorities);
    }
}
