package dev.voidcraft.model.combat;

import java.util.Objects;

/**
 * A ship's combat status changed: the event the match runtime (#313) consumes.
 *
 * @param before her record before
 * @param after her record now
 * @param tick the Voidcraft tick it changed on
 */
public record ShipCombatStatusChange(ShipCombatRecord before, ShipCombatRecord after, long tick) {

    public ShipCombatStatusChange {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        if (!before.ship().equals(after.ship())) {
            throw new IllegalArgumentException("a change is one ship's");
        }
        if (before.status() == after.status()) {
            throw new IllegalArgumentException("a change changes the status");
        }
    }
}
