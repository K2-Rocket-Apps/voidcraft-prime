package dev.voidcraft.model.lock;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/** A guided weapon's designated target: a whole ship, not a component. */
public record TargetRef(ShipKey ship) {
    public TargetRef {
        Objects.requireNonNull(ship, "ship");
    }
}
