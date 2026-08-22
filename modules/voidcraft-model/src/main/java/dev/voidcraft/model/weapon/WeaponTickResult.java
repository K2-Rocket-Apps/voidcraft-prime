package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * @param next the state after this tick's charging, cooling, and cooldown decrement
 * @param demand watts requested this tick, before {@link #delivered} was known
 * @param delivered watts actually delivered this tick
 * @param damagingTick true when {@code next.heat()} is at or above the tuning's damaging threshold
 */
public record WeaponTickResult(WeaponState next, int demand, int delivered, boolean damagingTick) {

    public WeaponTickResult {
        Objects.requireNonNull(next, "next");
    }
}
