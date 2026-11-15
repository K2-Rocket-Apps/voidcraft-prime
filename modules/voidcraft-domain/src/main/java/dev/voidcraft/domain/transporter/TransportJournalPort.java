package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;

/**
 * The transport journal (ADR-0153). The server thread hands it records and never waits on a disk: an
 * {@link TransportJournalEntry.Intent} is forced to storage by the journal's own thread, which then marks it durable;
 * {@code Committed} and {@code Settled} records are written without forcing.
 */
public interface TransportJournalPort {

    /**
     * @param entry a record to append
     */
    void append(TransportJournalEntry entry);

    /**
     * @param operation an operation whose intent was appended
     * @return whether its intent is on storage
     */
    boolean durable(TransportOperationId operation);

    /** @return this boot's epoch: every operation id minted in it carries it */
    long serverEpoch();
}
