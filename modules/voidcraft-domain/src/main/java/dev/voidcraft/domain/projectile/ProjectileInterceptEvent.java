package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed point-defense kill, for presentation hooks.
 *
 * <p>Emitted only after point defense committed the intercept, so the counter-fire flash spawns
 * from an authoritative outcome rather than a fabricated animation. It does not carry which
 * point-defense mount or ship fired the intercepting shot, or what the intercepted projectile had
 * been targeting — neither is presentation's to know.
 *
 * <p>Task 16 adds {@code dimension}; see {@link ProjectileLaunchEvent}'s javadoc for why.
 *
 * @param key the intercepted projectile's identity
 * @param dimension the dimension this intercept occurred in
 * @param position the intercept point in world space
 * @param tick the committing tick
 */
public record ProjectileInterceptEvent(
        ProjectileKey key, DimensionKey dimension, WorldPoint position, TickStamp tick) {

    public ProjectileInterceptEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(tick, "tick");
    }
}
