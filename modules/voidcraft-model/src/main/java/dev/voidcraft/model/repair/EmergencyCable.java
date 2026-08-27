package dev.voidcraft.model.repair;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/** A temporary physical emergency cable and the server tick on which it must be removed. */
public record EmergencyCable(ShipHandle ship, BlockCell cell, long expiresAtTick) {

    public EmergencyCable {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        if (expiresAtTick <= 0L) {
            throw new IllegalArgumentException("emergency cable expiry tick must be positive");
        }
    }
}
