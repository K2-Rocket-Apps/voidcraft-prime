package dev.voidcraft.model.repair;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Durable bounded temporary-cable state for one ship. */
public record EmergencyCableShipSnapshot(ShipKey ship, List<EmergencyCablePersistEntry> cables) {

    public EmergencyCableShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        cables = List.copyOf(Objects.requireNonNull(cables, "cables"));
        Set<BlockCell> cells = new HashSet<>();
        for (EmergencyCablePersistEntry cable : cables) {
            if (!cells.add(cable.cell())) {
                throw new IllegalArgumentException("emergency cable snapshot contains duplicate cell " + cable.cell());
            }
        }
    }

    /** Whether no temporary cable must survive for this ship. */
    public boolean isEmpty() {
        return cables.isEmpty();
    }
}
