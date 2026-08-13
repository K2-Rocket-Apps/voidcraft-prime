package dev.voidcraft.persistence.component;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One ship's components as a persistable unit.
 *
 * @param ship the owning ship
 * @param records every live record on that ship, defensively copied
 */
public record ComponentShipSnapshot(ShipKey ship, List<ComponentRecord> records) {

    public ComponentShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(records, "records");
        records = List.copyOf(records);
        Set<ComponentKey> seen = new HashSet<>();
        for (ComponentRecord record : records) {
            if (!record.ship().equals(ship)) {
                throw new IllegalArgumentException(
                        "snapshot for " + ship + " contains a record owned by " + record.ship());
            }
            if (!seen.add(record.key())) {
                throw new IllegalArgumentException("duplicate component key in snapshot: " + record.key());
            }
        }
    }
}
