package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * Every ship that carries one label, as {@link ShipConstructionPort#shipsLabelled} found them.
 *
 * @param ships the keys of the ships Voidcraft has discovered, in the order the port found them
 * @param undiscovered how many more carry the label that Voidcraft has not discovered yet, so no key exists for them
 */
public record Labelled(List<ShipKey> ships, int undiscovered) {

    public Labelled {
        Objects.requireNonNull(ships, "ships");
        ships = List.copyOf(ships);
        if (undiscovered < 0) {
            throw new IllegalArgumentException("undiscovered is not negative: " + undiscovered);
        }
    }

    /** @return no ship at all carries the label */
    public boolean none() {
        return ships.isEmpty() && undiscovered == 0;
    }
}
