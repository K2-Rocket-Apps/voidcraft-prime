package dev.voidcraft.model.projectile;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import java.util.Objects;

/**
 * The point a server-laid shot picked on the target, relative to its model anchor.
 * A round carries no world position here. Its lock supplies that independently every tick.
 *
 * @param offset displacement from the believed anchor in target axes, in metres
 * @param orientation the last attitude the firing solution supplied, held fixed without an earned update
 */
public record ProjectileAim(ModelVector offset, Rotation orientation) {

    public ProjectileAim {
        Objects.requireNonNull(offset, "offset");
        Objects.requireNonNull(orientation, "orientation");
    }
}
