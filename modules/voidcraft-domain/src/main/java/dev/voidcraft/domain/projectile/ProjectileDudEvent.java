package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One round that met a hull before its warhead armed, and stopped there without detonating.
 *
 * <p>A round cannot fly through a hull just because its fuse is not yet live: before this event
 * existed an unarmed torpedo skipped every contact test and passed straight through a target 90 m
 * off its launcher. It now ends at the first cell of any ship other than its own launcher's, as a
 * dud: no warhead, no damage request, and a distinct outcome for the seat that launched it. The
 * arming delay itself — what keeps a round from detonating in its own tube — is unchanged.
 *
 * @param key the round's identity
 * @param dimension the dimension it ended in
 * @param point where on the struck hull it stopped
 * @param struck the ship it met
 * @param tick the committing tick
 */
public record ProjectileDudEvent(
        ProjectileKey key, DimensionKey dimension, WorldPoint point, ShipKey struck, TickStamp tick) {

    public ProjectileDudEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(struck, "struck");
        Objects.requireNonNull(tick, "tick");
    }
}
