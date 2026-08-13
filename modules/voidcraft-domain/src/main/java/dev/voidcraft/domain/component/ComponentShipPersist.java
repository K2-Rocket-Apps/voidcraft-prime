package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * One ship's records as they were when a persist snapshot was taken.
 *
 * @param ship the ship
 * @param generation the ship's dirty generation at snapshot time; a later mutation bumps it so an
 *     acknowledgement of this snapshot cannot clear the new dirty bit
 * @param records the live records to write
 */
public record ComponentShipPersist(ShipKey ship, long generation, List<ComponentRecord> records) {

    public ComponentShipPersist {
        Objects.requireNonNull(ship, "ship");
        if (generation < 0L) {
            throw new IllegalArgumentException("generation must be non-negative, got " + generation);
        }
        records = List.copyOf(Objects.requireNonNull(records, "records"));
    }
}
