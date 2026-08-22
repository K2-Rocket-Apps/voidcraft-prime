package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileKey;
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
 * @param key the launched projectile's identity
 * @param kind which family of munition this is
 * @param position the launch point in world space
 * @param velocity the launch velocity in world space
 * @param tick the committing tick
 */
public record ProjectileLaunchEvent(
        ProjectileKey key,
        MunitionKind kind,
        WorldPoint position,
        WorldVector velocity,
        TickStamp tick) {

    public ProjectileLaunchEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(tick, "tick");
    }
}
