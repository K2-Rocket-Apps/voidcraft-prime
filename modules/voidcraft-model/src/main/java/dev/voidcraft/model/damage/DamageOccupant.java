package dev.voidcraft.model.damage;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * A component occupying a cell the hull knows about. Identity and ship-local cell are preserved.
 *
 * @param key the stable component identity
 * @param cell the ship-local cell
 * @param health remaining integrity
 */
public record DamageOccupant(ComponentKey key, BlockCell cell, ComponentHealth health) {

    public DamageOccupant {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(health, "health");
    }
}
