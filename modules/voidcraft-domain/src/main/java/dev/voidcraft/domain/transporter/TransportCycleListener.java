package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Told the authoritative moments of every transport (ADR-0152, plan section 14.5), so the presentation can be driven
 * by them and never decide them: the sequence began, the passengers were moved, the operation ended.
 */
public interface TransportCycleListener {

    /** Hears nothing. */
    TransportCycleListener NONE = new TransportCycleListener() {
    };

    /**
     * @param first one listener
     * @param second another
     * @return a listener that tells both, in that order
     */
    static TransportCycleListener both(TransportCycleListener first, TransportCycleListener second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        return new TransportCycleListener() {
            @Override
            public void started(TransportOperationId operation, List<Leg> legs, long tick) {
                first.started(operation, legs, tick);
                second.started(operation, legs, tick);
            }

            @Override
            public void committed(TransportOperationId operation, List<UUID> moved, long tick) {
                first.committed(operation, moved, tick);
                second.committed(operation, moved, tick);
            }

            @Override
            public void ended(TransportOperationId operation, boolean completed, long tick) {
                first.ended(operation, completed, tick);
                second.ended(operation, completed, tick);
            }
        };
    }

    /**
     * One passenger's leg: where they leave from, a ship-local slot or (for a recall) a place in the world, and the
     * ship-local slot they arrive on.
     *
     * @param actor the passenger
     * @param from where they leave from
     * @param destinationShip the ship they arrive on
     * @param to their destination slot, in that ship's model space
     */
    record Leg(UUID actor, TransportAnchor from, ShipKey destinationShip, ModelPoint to) {

        public Leg {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(destinationShip, "destinationShip");
            Objects.requireNonNull(to, "to");
        }

        /**
         * A leg from one ship's slot to another's.
         *
         * @param actor the passenger
         * @param sourceShip the ship they leave
         * @param from their source slot, in that ship's model space
         * @param destinationShip the ship they arrive on
         * @param to their destination slot
         */
        public Leg(UUID actor, ShipKey sourceShip, ModelPoint from, ShipKey destinationShip, ModelPoint to) {
            this(actor, new TransportAnchor.Ship(sourceShip, from), destinationShip, to);
        }
    }

    /**
     * The sequence began: ENERGIZE was accepted.
     *
     * @param operation the operation
     * @param legs its passengers
     * @param tick the tick it began, the sequence's tick 0
     */
    default void started(TransportOperationId operation, List<Leg> legs, long tick) {
    }

    /**
     * The passengers were moved, in P8 of the commit tick.
     *
     * @param operation the operation
     * @param moved who was moved
     * @param tick the tick
     */
    default void committed(TransportOperationId operation, List<UUID> moved, long tick) {
    }

    /**
     * The operation ended.
     *
     * @param operation the operation
     * @param completed whether anyone was moved; false for a cancel or an abort at the commit
     * @param tick the tick
     */
    default void ended(TransportOperationId operation, boolean completed, long tick) {
    }
}
