package dev.voidcraft.model.repair;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Immutable bounded outstanding-repair state for one logical ship. */
public record RepairShipSnapshot(ShipKey ship, long version, List<RepairTaskPersistEntry> tasks) {

    public RepairShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        if (version < 0L) {
            throw new IllegalArgumentException("repair snapshot version cannot be negative");
        }
        tasks = List.copyOf(Objects.requireNonNull(tasks, "tasks"));
        Set<RepairTaskId> ids = new HashSet<>();
        for (RepairTaskPersistEntry task : tasks) {
            if (!ids.add(task.id())) {
                throw new IllegalArgumentException("repair snapshot contains duplicate task id " + task.id());
            }
        }
    }

    /** Whether this snapshot contains no outstanding repair work. */
    public boolean isEmpty() {
        return tasks.isEmpty();
    }
}
