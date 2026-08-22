package dev.voidcraft.model.launcher;

import java.util.Objects;

/**
 * @param next the state after this tick's cooling and cooldown decrement
 * @param demand watts requested this tick, before {@link #delivered} was known
 * @param delivered watts actually delivered this tick
 * @param damagingTick true when {@code next.heat()} is at or above the tuning's damaging
 *     threshold
 */
public record LauncherTickResult(LauncherState next, int demand, int delivered, boolean damagingTick) {

    public LauncherTickResult {
        Objects.requireNonNull(next, "next");
    }
}
