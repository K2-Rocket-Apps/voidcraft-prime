package dev.voidcraft.persistence.space;

import dev.voidcraft.domain.vessel.VesselLedger;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * The vessel ledger over a {@link VesselLedgerStore}: read once at construction, held in memory, and written whole by
 * one daemon writer thread (ADR-0111 D6, ADR-0003 D7).
 *
 * <p>{@link #put} changes the in-memory ledger first and hands the writer an immutable copy, so two puts in a row
 * land in order. The callbacks of a finished write are queued and run only from {@link #drain()}, on the caller's
 * (game) thread, never on the writer's. A ledger whose file cannot be read, or was written by a newer build, is not
 * {@linkplain #usable() usable}, and refuses every {@link #put}: the file is never overwritten.
 *
 * <p>Thread ownership: every method but the writer task is for the game thread.
 */
public final class AsyncVesselLedger implements VesselLedger, AutoCloseable {

    private static final long SHUTDOWN_WAIT_SECONDS = 30L;

    private final VesselLedgerStore store;
    private final ExecutorService writer;
    private final ConcurrentLinkedQueue<Runnable> completions = new ConcurrentLinkedQueue<>();
    private final boolean usable;
    private final String unusableReason;
    private VesselLedgerSnapshot snapshot;

    /**
     * @param store where the ledger lives; read now, and never replaced if it cannot be read
     */
    public AsyncVesselLedger(VesselLedgerStore store) {
        this.store = Objects.requireNonNull(store, "store");
        VesselLedgerSnapshot loaded = VesselLedgerSnapshot.empty();
        boolean ok = true;
        String reason = "";
        try {
            loaded = store.load().orElse(loaded);
        } catch (CorruptSpaceDataException | UnsupportedSpaceSchemaException | java.io.UncheckedIOException e) {
            ok = false;
            reason = e.getMessage();
        }
        this.snapshot = loaded;
        this.usable = ok;
        this.unusableReason = reason;
        this.writer = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "voidcraft-vessel-ledger-writer");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public boolean usable() {
        return usable;
    }

    @Override
    public String unusableReason() {
        return unusableReason;
    }

    @Override
    public List<VesselLedgerRecord> records() {
        return snapshot.records();
    }

    @Override
    public Optional<VesselLedgerRecord> record(CelestialKey key, int revision) {
        Objects.requireNonNull(key, "key");
        for (VesselLedgerRecord record : snapshot.records()) {
            if (record.key().equals(key) && record.revision() == revision) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    @Override
    public void put(VesselLedgerRecord record, Runnable onDurable, Runnable onFailed) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(onDurable, "onDurable");
        Objects.requireNonNull(onFailed, "onFailed");
        if (!usable) {
            throw new IllegalStateException("the vessel ledger is not usable (" + unusableReason
                    + "), so nothing may be written over it");
        }
        VesselLedgerSnapshot next;
        try {
            next = snapshot.with(record);
        } catch (IllegalArgumentException full) {
            completions.add(onFailed);
            return;
        }
        snapshot = next;
        writer.execute(() -> {
            try {
                store.save(next);
                completions.add(onDurable);
            } catch (RuntimeException failed) {
                completions.add(onFailed);
            }
        });
    }

    @Override
    public void drain() {
        for (Runnable done = completions.poll(); done != null; done = completions.poll()) {
            done.run();
        }
    }

    /** Waits up to 30 seconds for the writes already handed to the writer, then stops it. */
    public void flushForShutdown() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        flushForShutdown();
    }
}
