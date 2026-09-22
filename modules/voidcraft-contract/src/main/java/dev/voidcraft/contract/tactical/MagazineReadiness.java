package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Objects;

/**
 * The magazine feeding one launcher: what it holds and how fast it is refilling.
 *
 * @param loadedKind the munition racked in it
 * @param rounds rounds loaded, 0 to {@code capacity}
 * @param capacity the most rounds it can hold, positive
 * @param reloadSeconds whole seconds until the next round is racked, rounded up; zero when full
 * @param operational whether the magazine can still feed its launcher
 */
public record MagazineReadiness(
        MunitionKind loadedKind, int rounds, int capacity, int reloadSeconds, boolean operational) {

    /** The largest capacity one row carries: the ceiling of the unsigned byte it rides as. */
    public static final int MAXIMUM_CAPACITY = 255;

    public MagazineReadiness {
        Objects.requireNonNull(loadedKind, "loadedKind");
        TacticalReadinessProjection.requireRange(capacity, 1, MAXIMUM_CAPACITY, "capacity");
        TacticalReadinessProjection.requireRange(rounds, 0, capacity, "rounds");
        TacticalReadinessProjection.requireSeconds(reloadSeconds, "reloadSeconds");
    }
}
