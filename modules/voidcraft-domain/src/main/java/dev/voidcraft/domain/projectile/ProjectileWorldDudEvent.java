package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** A round stopped at a world obstruction without a live, loaded warhead detonation. */
public record ProjectileWorldDudEvent(
        ProjectileKey key, DimensionKey dimension, WorldPoint point, TickStamp tick) {

    public ProjectileWorldDudEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(tick, "tick");
    }
}
