package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Where the server holds the players a transporter may move (ADR-0152). The adapter reads its own entity positions and
 * answers in the ship's model space; nothing here comes from a client.
 */
public interface TransportPassengerPort {

    /**
     * The living, connected players whose feet are on a pad's top.
     *
     * @param ship the ship the pad is on
     * @param pad the pad's cell
     * @return each one, in no particular order
     */
    List<Passenger> standingOn(ShipHandle ship, BlockCell pad);

    /**
     * Where one player's feet are now.
     *
     * @param actor the player
     * @param ship the ship whose model space to answer in
     * @return their feet, empty when they are dead, disconnected or in another dimension
     */
    Optional<Passenger> find(UUID actor, ShipHandle ship);

    /**
     * One player where the server has them.
     *
     * @param actor the player's id
     * @param feet their feet in the ship's model space
     * @param yawDegrees the way they face, kept on arrival
     */
    record Passenger(UUID actor, ModelPoint feet, double yawDegrees) {

        public Passenger {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(feet, "feet");
            if (!Double.isFinite(yawDegrees)) {
                throw new IllegalArgumentException("yaw must be finite, got " + yawDegrees);
            }
        }
    }
}
