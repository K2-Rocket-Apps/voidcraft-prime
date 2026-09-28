package dev.voidcraft.application.transit;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transit.TurboliftFault;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.Objects;

/** The server's answer to one turbolift ride (Issue #281): where the rider goes, or why not. */
public sealed interface TurboliftRide {

    /**
     * The ride goes: the platform moves the rider's feet to {@code feet}, on the server thread.
     *
     * <p>{@code feet} is where the pad is in the world on the tick the ride was decided. A ship under
     * way carries her pad on past it in the ticks the move takes to reach the rider's client, so
     * {@code shipFeet} names the same point in her own frame, which does not move: a client whose
     * artificial gravity holds the rider (ADR-0079) lands them there exactly.
     *
     * @param dimension the dimension the destination pad is in now
     * @param feet where the rider stands, on top of the destination pad, in world space now
     * @param stop the stop arrived at
     * @param ship the ship the car belongs to
     * @param shipFeet the same point as {@code feet}, in that ship's own frame
     */
    record Arrived(DimensionKey dimension, WorldPoint feet, TurboliftStop stop, ShipKey ship, ModelPoint shipFeet)
            implements TurboliftRide {

        public Arrived {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(feet, "feet");
            Objects.requireNonNull(stop, "stop");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(shipFeet, "shipFeet");
        }
    }

    /**
     * The ride does not go, and nothing moved.
     *
     * @param fault why
     */
    record Refused(TurboliftFault fault) implements TurboliftRide {

        public Refused {
            Objects.requireNonNull(fault, "fault");
        }
    }
}
