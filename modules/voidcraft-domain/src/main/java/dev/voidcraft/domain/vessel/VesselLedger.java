package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import java.util.List;
import java.util.Optional;

/**
 * What the world cannot say about the vessels content built: the decisions that were taken, written before the world
 * was changed (ADR-0111 D6).
 *
 * <p>The game thread reads and writes it; the bytes reach the disk on a writer thread of the implementation's own, and
 * a write is told to have finished only from {@link #drain()}, on the game thread, so nothing here ever blocks a tick
 * (ADR-0003 D7).
 */
public interface VesselLedger {

    /** @return false when the file could not be read or is newer than this build: nothing may be spawned */
    boolean usable();

    /** @return why it is not usable, or an empty string */
    String unusableReason();

    /** @return every record, in the order each was first written */
    List<VesselLedgerRecord> records();

    /**
     * @param key a vessel's content key
     * @param revision a declaration's revision
     * @return the record for that pair, if there is one
     */
    Optional<VesselLedgerRecord> record(CelestialKey key, int revision);

    /**
     * Adds or replaces a record and writes the whole ledger. The in-memory ledger is changed at once; the write
     * finishes later, and {@code onDurable} runs from {@link #drain()} once it has. If the write fails (or the ledger
     * has no room), {@code onFailed} runs there instead.
     *
     * @param record the record to hold
     * @param onDurable run on the game thread when the bytes are on the disk
     * @param onFailed run on the game thread when they could not be written
     * @throws IllegalStateException when the ledger is not {@link #usable()}: nothing may overwrite a file this build
     *     could not read
     */
    void put(VesselLedgerRecord record, Runnable onDurable, Runnable onFailed);

    /** Runs the callbacks of the writes that have finished. Game thread, once a tick. */
    void drain();
}
