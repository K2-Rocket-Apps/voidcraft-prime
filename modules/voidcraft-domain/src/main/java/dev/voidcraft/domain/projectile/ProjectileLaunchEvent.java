package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed guided-weapon launch, for presentation hooks.
 *
 * <p>Emitted only after the round left the tube, so the launch flare and trail spawn from an
 * authoritative outcome rather than a fabricated animation. Carries only what a nearby observer
 * could see with their own eyes: which family of munition left, and where and how fast. It does not
 * carry the target, the launcher's component, the firing ship, or any lock-quality knowledge — that
 * is sensor and attribution knowledge this event's consumers must never see.
 *
 * <p><b>Task 16 addition:</b> {@code dimension} was not on this record when Task 15 committed it.
 * A presentation hook that broadcasts to clients (Task 16's {@code ProjectileBroadcastHook}) needs
 * to know which dimension's players to notify, and {@link WorldPoint} is dimension-agnostic by
 * design (mirroring {@code ProjectileRegistry}'s own javadoc on why a projectile's world position
 * never carries its dimension). Adding the field here, on this issue's own not-yet-consumed event
 * shape, is a small and self-contained fix rather than a workaround.
 *
 * @param key the launched projectile's identity
 * @param dimension the dimension this launch occurred in
 * @param kind which family of munition this is
 * @param position the launch point in world space
 * @param velocity the launch velocity in world space
 * @param tick the committing tick
 */
public record ProjectileLaunchEvent(
        ProjectileKey key,
        DimensionKey dimension,
        MunitionKind kind,
        WorldPoint position,
        WorldVector velocity,
        TickStamp tick) {

    public ProjectileLaunchEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(tick, "tick");
    }
}
