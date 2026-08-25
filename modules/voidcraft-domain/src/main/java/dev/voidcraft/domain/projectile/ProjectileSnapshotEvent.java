package dev.voidcraft.domain.projectile;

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
 * <p><b>Task 16 fix-round removal:</b> this record carried a {@code MunitionKind kind} field until a
 * review found that {@code ProjectileSystem.tick} never actually fired {@code onSnapshot} at all —
 * a munition kind is not obtainable from a live {@code ProjectileState}/{@code ProjectileTuning}
 * (Task 1's shapes) without either a fragile reverse-lookup against {@code torpedoDefaults()}/
 * {@code missileDefaults()} or reopening {@code ProjectileState} to add a field, and this event's
 * own wire counterpart, {@code ProjectileEventPacket.Payload} (the one every other hook already
 * sends), has no munition-kind field either — a client instead learns a projectile's munition kind
 * once, from the one-shot {@link ProjectileLaunchEvent}, keyed by {@code projectileVisualId}. A
 * periodic snapshot needs no field that never changes over one projectile's flight, so it is
 * removed here rather than solved for, and {@code onSnapshot} is now actually wired (on a bounded
 * cadence — see {@code ProjectileSystem.SNAPSHOT_INTERVAL_TICKS}).
 *
 * @param key the projectile's identity
 * @param dimension the dimension this snapshot occurred in
 * @param position the current position in world space
 * @param velocity the current velocity in world space
 * @param tick the committing tick
 */
public record ProjectileSnapshotEvent(
        ProjectileKey key,
        DimensionKey dimension,
        WorldPoint position,
        WorldVector velocity,
        TickStamp tick) {

    public ProjectileSnapshotEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(tick, "tick");
    }
}
