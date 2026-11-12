package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** A Nullstar detonated: the presentation fact the client flash/shockwave packet is built from. */
public record NullstarDetonateEvent(
        ProjectileKey key, ComponentGrade grade, DimensionKey dimension, WorldPoint point,
        WorldVector forward, TickStamp tick) {

    public NullstarDetonateEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(tick, "tick");
    }

    @FunctionalInterface
    public interface Listener {
        void onDetonate(NullstarDetonateEvent event);
    }
}
