package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One periodic in-flight trajectory update, for presentation hooks.
 *
 * <p>Emitted while a projectile is in flight so its rendered trail and model can track the
 * authoritative simulation rather than dead-reckoning indefinitely from the launch event alone. It
 * carries the same presentation-safe shape as {@link ProjectileLaunchEvent}: no target, no
 * lock-quality knowledge, no launching component, and no owning ship.
 *
 * <p>Task 16 adds {@code dimension}; see {@link ProjectileLaunchEvent}'s javadoc for why.
 *
 * @param key the projectile's identity
 * @param dimension the dimension this snapshot occurred in
 * @param kind which family of munition this is
 * @param position the current position in world space
 * @param velocity the current velocity in world space
 * @param tick the committing tick
 */
public record ProjectileSnapshotEvent(
        ProjectileKey key,
        DimensionKey dimension,
        MunitionKind kind,
        WorldPoint position,
        WorldVector velocity,
        TickStamp tick) {

    public ProjectileSnapshotEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(tick, "tick");
    }
}
