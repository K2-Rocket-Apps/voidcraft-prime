package dev.voidcraft.model.transporter;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.UUID;

/**
 * One passenger's move, as P7 resolved it for this tick (ADR-0153 D1).
 *
 * @param actor the passenger's player id
 * @param from where they stood when the plan was made
 * @param to the destination slot, in its own space (a ship anchor stays ship-local)
 * @param resolvedFeet the destination feet in world space, through the destination frame of this tick
 * @param arrivalVelocity the destination point's world velocity, {@code v + ω × r}, in metres a second
 * @param destinationDimension the dimension the passenger arrives in
 * @param yawDegrees the facing on arrival
 */
public record ActorMove(UUID actor, TransportAnchor from, TransportAnchor to, WorldPoint resolvedFeet,
        WorldVector arrivalVelocity, DimensionKey destinationDimension, double yawDegrees) {

    public ActorMove {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(resolvedFeet, "resolvedFeet");
        Objects.requireNonNull(arrivalVelocity, "arrivalVelocity");
        Objects.requireNonNull(destinationDimension, "destinationDimension");
        if (!Double.isFinite(resolvedFeet.x()) || !Double.isFinite(resolvedFeet.y())
                || !Double.isFinite(resolvedFeet.z())) {
            throw new IllegalArgumentException("resolved feet must be finite, got " + resolvedFeet);
        }
        if (!Double.isFinite(yawDegrees)) {
            throw new IllegalArgumentException("yaw must be finite, got " + yawDegrees);
        }
    }
}
