package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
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
            public void started(TransportOperationId operation, List<Leg> legs, long tick, TransportOperationKind kind,
                    int commitTick) {
                first.started(operation, legs, tick, kind, commitTick);
                second.started(operation, legs, tick, kind, commitTick);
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
     * One passenger's leg as the cycle sees it.
     *
     * @param actor the passenger
     * @param from where they leave from: a ship's deck, or a place in a dimension (a recall's holder)
     * @param destination where they arrive: a ship's deck, or a place in open space (an involuntary transport's
     *     exterior slot, ADR-0156 D5)
     */
    record Leg(UUID actor, TransportAnchor from, TransportAnchor destination) {

        public Leg {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(destination, "destination");
        }

        /**
         * A leg that arrives on a ship's deck.
         *
         * @param actor the passenger
         * @param from where they leave from
         * @param destinationShip the ship they arrive on
         * @param to their feet there, in her model space
         */
        public Leg(UUID actor, TransportAnchor from, ShipKey destinationShip, ModelPoint to) {
            this(actor, from, new TransportAnchor.Ship(destinationShip, to));
        }

        /**
         * A leg from one ship's deck to another's.
         *
         * @param actor the passenger
         * @param sourceShip the ship they leave
         * @param from their feet there
         * @param destinationShip the ship they arrive on
         * @param to their feet there
         */
        public Leg(UUID actor, ShipKey sourceShip, ModelPoint from, ShipKey destinationShip, ModelPoint to) {
            this(actor, new TransportAnchor.Ship(sourceShip, from), destinationShip, to);
        }

        /** @return the ship the leg arrives on, empty when it arrives in open space */
        public java.util.Optional<ShipKey> destinationShip() {
            return destination instanceof TransportAnchor.Ship ship ? java.util.Optional.of(ship.ship())
                    : java.util.Optional.empty();
        }
    }

    /**
     * The sequence began: ENERGIZE was accepted.
     *
     * @param operation the operation
     * @param legs every passenger's leg
     * @param tick the tick
     */
    default void started(TransportOperationId operation, List<Leg> legs, long tick) {
    }

    /**
     * The sequence began, with what kind of operation it is and when its commit falls (plan section 14.2: an
     * involuntary transport is drawn red-violet and stretched to its warning, an emergency one pulses amber). By
     * default the same as {@link #started(TransportOperationId, List, long)}.
     *
     * @param operation the operation
     * @param legs every passenger's leg
     * @param tick the tick
     * @param kind the operation's kind
     * @param commitTick the sequence tick of its commit
     */
    default void started(TransportOperationId operation, List<Leg> legs, long tick, TransportOperationKind kind,
            int commitTick) {
        started(operation, legs, tick);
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
