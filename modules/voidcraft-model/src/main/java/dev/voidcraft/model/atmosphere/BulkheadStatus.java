package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/** One localized door outcome suitable for damage-control, bridge, and diagnostic views. */
public record BulkheadStatus(
        ComponentKey component,
        BlockCell cell,
        DoorControlMode controlMode,
        boolean open,
        BulkheadOutcome outcome,
        Optional<ConnectionId> connection,
        int demandWatts,
        int servedWatts) {

    public BulkheadStatus {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(controlMode, "controlMode");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(connection, "connection");
        if (demandWatts < 0 || servedWatts < 0 || servedWatts > demandWatts) {
            throw new IllegalArgumentException("bulkhead watts are inconsistent");
        }
    }
}
