package dev.voidcraft.model.helm;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * A client-presented pose. Never an input to allocation, damage, or actuator availability.
 *
 * @param ship the ship
 * @param position presented world position
 * @param orientation presented orientation
 * @param linearVelocityMetresPerSecond presented linear velocity
 * @param angularVelocityRadiansPerSecond presented angular velocity
 * @param reconciled whether this pose was snapped to a server sample this step
 */
public record PresentedPose(
        ShipKey ship,
        WorldPoint position,
        Rotation orientation,
        WorldVector linearVelocityMetresPerSecond,
        WorldVector angularVelocityRadiansPerSecond,
        boolean reconciled) {

    public PresentedPose {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(orientation, "orientation");
        Objects.requireNonNull(linearVelocityMetresPerSecond, "linearVelocityMetresPerSecond");
        Objects.requireNonNull(angularVelocityRadiansPerSecond, "angularVelocityRadiansPerSecond");
    }
}
