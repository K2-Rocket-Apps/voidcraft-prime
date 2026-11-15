package dev.voidcraft.persistence.planet;

import dev.voidcraft.domain.planet.PlanetJournal;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Receipt;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Two outstanding immutable jobs maximum, one writer, publication only on the owner thread. A failed or uncertain
 * write permanently poisons this instance: a queued successor cannot make an older speculative state authoritative.
 */
public final class AsyncPlanetJournal implements PlanetJournal, AutoCloseable {
    private static final int MAX_JOBS = 2;
    private final Thread owner = Thread.currentThread();
    private final PlanetJournalStore store;
    private final PlanetJournalCodec codec = new PlanetJournalCodec();
    private final ExecutorService writer;
    private final AtomicReference<Fault> failure = new AtomicReference<>(Fault.NONE);
    private final ConcurrentLinkedQueue<Finished> completions = new ConcurrentLinkedQueue<>();
    private final Map<Long, JournalState> pending = new HashMap<>();
    private JournalState durable;
    private JournalState submitted;
    private long token;
    private boolean closed;
    private final boolean loaded;

    private record Finished(long token, JournalState state, Fault fault) { }

    public AsyncPlanetJournal(PlanetJournalStore store, UUID expectedJournal) {
        this.store = Objects.requireNonNull(store, "store");
        durable = JournalState.empty(Objects.requireNonNull(expectedJournal, "expectedJournal"));
        try {
            var bytes = store.read();
            if (bytes.isPresent()) {
                JournalState loaded = codec.decode(bytes.orElseThrow());
                if (!loaded.journal().equals(expectedJournal)) {
                    failure.set(Fault.CONFLICT);
                } else {
                    durable = loaded;
                }
            }
        } catch (PlanetJournalCodec.UnsupportedSchema unsupported) {
            failure.set(Fault.UNSUPPORTED_SCHEMA);
        } catch (IOException | RuntimeException unreadable) {
            failure.set(Fault.UNREADABLE);
        }
        loaded = failure.get() == Fault.NONE;
        submitted = durable;
        writer = Executors.newSingleThreadExecutor(job -> {
            Thread thread = new Thread(job, "voidcraft-planet-journal-writer");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override public boolean usable() {
        requireOwner();
        return !closed && failure.get() == Fault.NONE;
    }

    @Override public Fault fault() {
        requireOwner();
        return closed ? Fault.CLOSED : failure.get();
    }

    @Override public JournalState snapshot() {
        requireOwner();
        if (!loaded) { throw new IllegalStateException("no readable planet journal snapshot: " + failure.get()); }
        return durable;
    }

    @Override public String fingerprint(Request request) {
        requireOwner();
        return codec.fingerprint(request);
    }

    @Override public Submission submit(JournalState next, long expectedGeneration) {
        requireOwner();
        Objects.requireNonNull(next, "next");
        if (!usable()) { return refused(fault()); }
        if (pending.size() >= MAX_JOBS) { return refused(Fault.CAPACITY); }
        if (token == Long.MAX_VALUE || submitted.generation() == Long.MAX_VALUE) {
            return refused(Fault.SEQUENCE_EXHAUSTED);
        }
        if (expectedGeneration != submitted.generation() || !validSuccessor(submitted, next)) {
            return refused(Fault.CONFLICT);
        }
        long writeToken = ++token;
        pending.put(writeToken, next);
        submitted = next;
        writer.execute(() -> write(writeToken, next));
        return new Submission(true, writeToken, Fault.NONE);
    }

    private void write(long writeToken, JournalState next) {
        Fault result = failure.get();
        if (result == Fault.NONE) {
            try {
                // Encoding reads owned immutable snapshots. No background worker reads world or engine objects.
                store.write(codec.encode(next));
            } catch (IllegalArgumentException malformed) {
                result = Fault.CONFLICT;
                failure.compareAndSet(Fault.NONE, result);
            } catch (IOException | RuntimeException storageFailure) {
                result = Fault.DURABILITY_UNAVAILABLE;
                failure.compareAndSet(Fault.NONE, result);
            }
        }
        completions.add(new Finished(writeToken, next, result));
    }

    @Override public List<WriteCompletion> drain() {
        requireOwner();
        List<WriteCompletion> result = new ArrayList<>(MAX_JOBS);
        for (int i = 0; i < MAX_JOBS; i++) {
            Finished done = completions.poll();
            if (done == null) { break; }
            JournalState expected = pending.remove(done.token());
            Fault current = fault();
            Fault fault = current != Fault.NONE ? current : done.fault();
            if (expected == null || !expected.equals(done.state())
                    || done.state().generation() != durable.generation() + 1) {
                fault = fault == Fault.NONE ? Fault.CONFLICT : fault;
                failure.compareAndSet(Fault.NONE, fault);
            }
            if (fault == Fault.NONE) { durable = done.state(); }
            result.add(new WriteCompletion(done.token(), done.state().generation(), fault == Fault.NONE, fault));
        }
        return List.copyOf(result);
    }

    @Override public void invalidate(Fault reason) {
        requireOwner();
        if (reason == Fault.NONE) { throw new IllegalArgumentException("invalidation needs a fault"); }
        failure.compareAndSet(Fault.NONE, Objects.requireNonNull(reason, "reason"));
    }

    private boolean validSuccessor(JournalState old, JournalState next) {
        if (!old.journal().equals(next.journal()) || next.generation() != old.generation() + 1
                || next.allocatedThrough() < old.allocatedThrough()
                || next.allocatedThrough() - old.allocatedThrough() > 1
                || next.expiredThrough() < old.expiredThrough() || next.clockMillis() < old.clockMillis()) {
            return false;
        }
        Map<Long, Receipt> receipts = new HashMap<>();
        for (Receipt receipt : next.receipts()) { receipts.put(receipt.id().sequence(), receipt); }
        for (Receipt receipt : old.receipts()) {
            Receipt retained = receipts.get(receipt.id().sequence());
            if (retained == null) {
                // A queued watermark is not enough. Its acknowledgement must already be published on this thread.
                if (receipt.id().sequence() > durable.expiredThrough()) { return false; }
            } else if (!retained.equals(receipt)) {
                return false;
            }
        }
        if (old.active().isPresent()) {
            Record record = old.active().orElseThrow();
            if (next.allocatedThrough() != old.allocatedThrough()) { return false; }
            if (next.active().isEmpty()) {
                if (record.storagePending()) { return false; }
                if (record.stage() != Stage.TERMINAL) { return false; }
            } else {
                Record updated = next.active().orElseThrow();
                if (!record.manifest().request().equals(updated.manifest().request())) { return false; }
                if (record.stage().ordinal() >= Stage.INTENT_DURABLE.ordinal()
                        && !record.manifest().equals(updated.manifest())) { return false; }
            }
        }
        return true;
    }

    private static Submission refused(Fault fault) { return new Submission(false, 0, fault); }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("planet journal methods belong to the authoritative owner thread");
        }
    }

    /** Shutdown only; never wait on the tick path. A timed-out writer remains an unresolved storage outcome. */
    @Override public void close() {
        requireOwner();
        if (closed) { return; }
        closed = true;
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
                failure.compareAndSet(Fault.NONE, Fault.TIMEOUT);
                writer.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            failure.compareAndSet(Fault.NONE, Fault.TIMEOUT);
            writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
