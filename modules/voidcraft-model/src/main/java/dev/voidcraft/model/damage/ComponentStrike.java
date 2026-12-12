package dev.voidcraft.model.damage;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One component named by a cell the plan mutates. Identity and ship-local cell are preserved.
 *
 * @param key the stable component identity
 * @param cell the ship-local cell it occupies
 * @param healthBefore integrity before the strike
 * @param healthAfter integrity after the strike
 */
public record ComponentStrike(
        ComponentKey key, BlockCell cell, ComponentHealth healthBefore, ComponentHealth healthAfter) {

    public ComponentStrike {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(healthBefore, "healthBefore");
        Objects.requireNonNull(healthAfter, "healthAfter");
        if (healthAfter.maximum() != healthBefore.maximum()) {
            throw new IllegalArgumentException("a strike cannot change maximum integrity");
        }
        if (healthAfter.current() > healthBefore.current()) {
            throw new IllegalArgumentException("a damage strike cannot heal");
        }
    }

    /** A component loses the cell's removed points or all health if its occupied cell fails. */
    public static ComponentHealth healthAfterCellDamage(ComponentHealth before, int removed, boolean destroyed) {
        if (removed < 0) {
            throw new IllegalArgumentException("removed integrity must be non-negative");
        }
        return before.withCurrent(destroyed ? 0 : Math.max(0, before.current() - removed));
    }
}
