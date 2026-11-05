package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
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
    /**
     * Where a player is, anywhere (ADR-0152 Amendment 8): a recall's passenger is on no pad.
     *
     * @param actor the player
     * @return their presence, empty when they are not on the server, dead or a spectator
     */
    default Optional<Presence> locate(UUID actor) {
        return Optional.empty();
    }

    /**
     * A player's presence, for a recall.
     *
     * @param actor the player
     * @param dimension their dimension
     * @param feet their feet, world space
     * @param yawDegrees their facing
     * @param aboard the ship they are aboard, if any
     * @param health their health, 0 to 1
     * @param oxygen their suit's oxygen, 0 to 1, or -1 when they are not in vacuum
     * @param breached whether the room they stand in is open to vacuum or burning
     */
    record Presence(UUID actor, DimensionKey dimension, WorldPoint feet, double yawDegrees, Optional<ShipKey> aboard,
            double health, double oxygen, boolean breached) {

        public Presence {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(feet, "feet");
            Objects.requireNonNull(aboard, "aboard");
        }
    }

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
