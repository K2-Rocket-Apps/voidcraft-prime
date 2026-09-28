package dev.voidcraft.application.transit;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transit.TurboliftFault;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.Objects;

/** The server's answer to one turbolift ride (Issue #281): where the rider goes, or why not. */
public sealed interface TurboliftRide {

    /**
     * The ride goes: the platform moves the rider's feet to {@code feet}, on the server thread.
     *
     * @param dimension the dimension the destination pad is in now
     * @param feet where the rider stands, on top of the destination pad, in world space now
     * @param stop the stop arrived at
     */
    record Arrived(DimensionKey dimension, WorldPoint feet, TurboliftStop stop) implements TurboliftRide {

        public Arrived {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(feet, "feet");
            Objects.requireNonNull(stop, "stop");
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
