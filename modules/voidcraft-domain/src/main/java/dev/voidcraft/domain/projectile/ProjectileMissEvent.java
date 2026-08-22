package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed self-destruct or range-exceeded miss, for presentation hooks.
 *
 * <p>Emitted when a projectile's flight ends without a hit: fuel exhausted, its range budget
 * exceeded, or its self-destruct fuze tripped. {@code lastPosition} is where the flight ended, so a
 * fizzle or fade effect anchors on the last place the projectile actually was rather than an
 * extrapolation. It does not carry why the flight ended in domain terms, or any target it had been
 * pursuing — that reasoning is not presentation's to know.
 *
 * <p>Task 16 adds {@code dimension}; see {@link ProjectileLaunchEvent}'s javadoc for why.
 *
 * @param key the projectile's identity
 * @param dimension the dimension this miss occurred in
 * @param lastPosition the last world-space position before the flight ended
 * @param tick the committing tick
 */
public record ProjectileMissEvent(
        ProjectileKey key, DimensionKey dimension, WorldPoint lastPosition, TickStamp tick) {

    public ProjectileMissEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(lastPosition, "lastPosition");
        Objects.requireNonNull(tick, "tick");
    }
}
