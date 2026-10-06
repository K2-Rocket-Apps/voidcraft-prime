package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed guided-weapon impact, for presentation hooks.
 *
 * <p>Emitted only after the impact resolved against a hull, shield, or ordinary world block, so the flash and debris
 * spawn from an authoritative outcome rather than a fabricated animation. It does not carry the
 * struck ship, the target that was locked, or any damage outcome — the authoritative damage engine
 * (Issue #24) is the only owner of what actually happened at that point; this event is presentation
 * knowledge of where, not a second source of truth for what.
 *
 * <p>Task 16 adds {@code dimension}; see {@link ProjectileLaunchEvent}'s javadoc for why.
 *
 * @param key the projectile's identity
 * @param dimension the dimension this impact occurred in
 * @param position the impact point in world space
 * @param tick the committing tick
 * @param worldBlock whether the impact was a world-block detonation, with no direct ship damage request
 */
public record ProjectileImpactEvent(
        ProjectileKey key, DimensionKey dimension, WorldPoint position, TickStamp tick,
        boolean worldBlock) {

    public ProjectileImpactEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(tick, "tick");
    }

    /** Existing hull and shield impacts remain the default for callers without a world block. */
    public ProjectileImpactEvent(ProjectileKey key, DimensionKey dimension,
            WorldPoint position, TickStamp tick) {
        this(key, dimension, position, tick, false);
    }
}
