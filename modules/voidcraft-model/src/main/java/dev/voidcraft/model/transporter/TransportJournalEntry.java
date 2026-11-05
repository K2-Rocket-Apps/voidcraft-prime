package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentKey;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One record of the transport journal (ADR-0153 D2). It holds ids and anchors only: never an inventory, player NBT,
 * health or any other copy of a player, so nothing in the journal can ever duplicate one.
 */
public sealed interface TransportJournalEntry
        permits TransportJournalEntry.Intent, TransportJournalEntry.Committed, TransportJournalEntry.Settled {

    /** @return the operation the record belongs to */
    TransportOperationId operation();

    /** @return the server tick it was written at */
    long tick();

    /**
     * Written, durably, before any passenger may move.
     *
     * @param operation the operation
     * @param kind its kind
     * @param installation the source installation's core
     * @param moves each passenger with their source and destination anchors: 1 to {@link #MAX_PASSENGERS}, each
     *     passenger once
     * @param tick the server tick
     */
    record Intent(TransportOperationId operation, TransportOperationKind kind, ComponentKey installation,
            List<PlannedMove> moves, long tick) implements TransportJournalEntry {

        /** The most passengers one intent may name: well above any installation's pads. */
        public static final int MAX_PASSENGERS = 64;

        public Intent {
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(installation, "installation");
            moves = List.copyOf(Objects.requireNonNull(moves, "moves"));
            if (moves.isEmpty() || moves.size() > MAX_PASSENGERS) {
                throw new IllegalArgumentException("an intent names 1 to " + MAX_PASSENGERS + " passengers, got "
                        + moves.size());
            }
            Set<UUID> seen = new HashSet<>();
            for (PlannedMove move : moves) {
                if (!seen.add(move.actor())) {
                    throw new IllegalArgumentException("an intent names each passenger once, " + move.actor()
                            + " twice");
                }
            }
        }
    }

    /**
     * Written after one passenger was moved.
     *
     * @param operation the operation
     * @param actor the passenger
     * @param tick the server tick
     */
    record Committed(TransportOperationId operation, UUID actor, long tick) implements TransportJournalEntry {

        public Committed {
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(actor, "actor");
        }
    }

    /**
     * Written when an operation ended, normally or on recovery.
     *
     * @param operation the operation
     * @param outcome how it ended
     * @param tick the server tick
     */
    record Settled(TransportOperationId operation, Outcome outcome, long tick) implements TransportJournalEntry {

        public Settled {
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    /**
     * One passenger's planned move in an intent.
     *
     * @param actor the passenger
     * @param from the source anchor
     * @param to the destination anchor
     */
    record PlannedMove(UUID actor, TransportAnchor from, TransportAnchor to) {

        public PlannedMove {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    /** How an operation ended. Append only: the ordinal is on disk. */
    enum Outcome {
        /** Every passenger was moved or excluded and the sequence finished. */
        COMPLETED,
        /** Cancelled before the commit; nobody moved. */
        CANCELLED,
        /** Found unsettled at boot with no commit record: nothing was done to anyone. */
        RECOVERED_UNCERTAIN,
        /** Found unsettled at boot with commit records: nothing was done to anyone. */
        RECOVERED_COMMITTED
    }
}
