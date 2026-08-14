package dev.voidcraft.domain.component;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/** One dirty ship selected for bounded persistence capture. */
public record ComponentPersistTarget(ShipKey ship, long generation, boolean deleted) {

    public ComponentPersistTarget {
        Objects.requireNonNull(ship, "ship");
        if (generation < 0L) {
            throw new IllegalArgumentException("generation must be non-negative, got " + generation);
        }
    }
}
