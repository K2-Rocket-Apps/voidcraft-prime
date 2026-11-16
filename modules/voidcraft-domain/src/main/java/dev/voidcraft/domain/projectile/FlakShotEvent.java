package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One flak shell that left a barrel (Issue #716): the committed shot the turret's recoil, muzzle flash
 * and firing sound are drawn from. Emitted after the shell is in the projectile registry, never for a
 * refused or lost shot.
 *
 * @param key the shell
 * @param ship the firing ship
 * @param mount the firing cannon
 * @param grade its class
 * @param dimension where it was fired
 * @param muzzle the barrel tip the shell left from, world space
 * @param velocity the shell's world velocity, metres per tick
 * @param fuseMetres the server-set fuse distance
 * @param barrageIndex 0 for a single shot or the first Barrage shell, 1 and 2 for the others
 * @param barrage true when the shell belongs to a Capital Barrage
 * @param tick the tick it left the barrel
 */
public record FlakShotEvent(
        ProjectileKey key,
        ShipKey ship,
        ComponentKey mount,
        ComponentGrade grade,
        DimensionKey dimension,
        WorldPoint muzzle,
        WorldVector velocity,
        int fuseMetres,
        int barrageIndex,
        boolean barrage,
        TickStamp tick) {

    public FlakShotEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mount, "mount");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(muzzle, "muzzle");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(tick, "tick");
    }
}
