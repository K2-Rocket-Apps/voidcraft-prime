package dev.voidcraft.model.hazard;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/** Durable, bounded fire state for one ship. */
public record HazardShipSnapshot(ShipKey ship, List<HazardState> hazards) {

    public HazardShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(hazards, "hazards");
        hazards = List.copyOf(hazards);
    }

    public boolean isEmpty() {
        return hazards.isEmpty();
    }
}
