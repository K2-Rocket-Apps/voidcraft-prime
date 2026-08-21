package dev.voidcraft.persistence.damage;

import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.DamageState.IntegrityPage;
import dev.voidcraft.domain.damage.DamageState.PersistenceTarget;
import dev.voidcraft.domain.damage.DamageState.QueuePage;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/** Bounded game-thread capture with serialized off-thread damage file writes. */
@CalledOn(ThreadRole.GAME)
public final class AsyncDamagePersistence {

    public static final int DEFAULT_CAPTURE_BUDGET = 256;
    public static final int DEFAULT_MAX_CAPTURE_RECORDS = 1_004_096;

    private final DamageStore store;
    private final DamagePersister loader;
    private final int captureBudget;
    private final int maxCaptureRecords;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-damage-writer");
        thread.setDaemon(true);
        return thread;
    });
    private final ConcurrentLinkedQueue<Completion> completions = new ConcurrentLinkedQueue<>();
    private Optional<CaptureState> captureState = Optional.empty();
    private Optional<PersistenceTarget> rejectedTarget = Optional.empty();
    private Optional<ShipKey> lastSubmitted = Optional.empty();
    private boolean writeInFlight;

    public AsyncDamagePersistence(DamageStore store) {
        this(store, DEFAULT_CAPTURE_BUDGET, DEFAULT_MAX_CAPTURE_RECORDS);
    }

    public AsyncDamagePersistence(DamageStore store, int captureBudget) {
        this(store, captureBudget, DEFAULT_MAX_CAPTURE_RECORDS);
    }

    AsyncDamagePersistence(DamageStore store, int captureBudget, int maxCaptureRecords) {
        this.store = Objects.requireNonNull(store, "store");
        loader = new DamagePersister(store);
        if (captureBudget < 1 || maxCaptureRecords < captureBudget) {
            throw new IllegalArgumentException("damage persistence capture bounds are invalid");
        }
        this.captureBudget = captureBudget;
        this.maxCaptureRecords = maxCaptureRecords;
    }

    /** Restores durable state before the first server tick and rebases queue delays. */
    public int loadAll(DamageState state, TickStamp now) {
        return loader.loadAll(
                Objects.requireNonNull(state, "state"), Objects.requireNonNull(now, "now"));
    }

    /** Captures at most the configured number of immutable records during one P10 call. */
    public int capture(DamageState state) {
        Objects.requireNonNull(state, "state");
        if (writeInFlight) {
            return 0;
        }
        if (captureState.isEmpty()) {
            Optional<PersistenceTarget> selected = state.nextPersistenceTarget(lastSubmitted);
            if (selected.isEmpty()) {
                return 0;
            }
            PersistenceTarget target = selected.orElseThrow();
            if (sameGeneration(rejectedTarget, target)) {
                lastSubmitted = Optional.of(target.ship());
                return 0;
            }
            if (rejectedTarget.filter(rejected -> rejected.ship().equals(target.ship())).isPresent()) {
                rejectedTarget = Optional.empty();
            }
            if (target.deleted()) {
                submitDeletion(target);
                return 0;
            }
            if ((long) target.integrityCount() + target.queueCount() > maxCaptureRecords) {
                reject(target);
                return 0;
            }
            captureState = Optional.of(new CaptureState(target));
        }

        CaptureState active = captureState.orElseThrow();
        Optional<PersistenceTarget> current = state.persistenceTarget(active.target().ship());
        if (current.isEmpty()) {
            captureState = Optional.empty();
            return 0;
        }
        PersistenceTarget latest = current.orElseThrow();
        if (latest.deleted()) {
            captureState = Optional.empty();
            submitDeletion(latest);
            return 0;
        }
        if (latest.generation() != active.target().generation()) {
            if ((long) latest.integrityCount() + latest.queueCount() > maxCaptureRecords) {
                captureState = Optional.empty();
                reject(latest);
                return 0;
            }
            active = new CaptureState(latest);
            captureState = Optional.of(active);
        }

        int examined = 0;
        int remaining = captureBudget;
        if (!active.integrityComplete()) {
            IntegrityPage page = state.snapshotIntegrityAfter(
                    active.target().ship(), active.afterIntegrity(), remaining);
            active.addIntegrity(page.entries());
            active.advanceIntegrity(page.last(), page.exhausted());
            examined += page.entries().size();
            remaining -= page.entries().size();
        }
        if (remaining > 0 && active.integrityComplete() && !active.queueComplete()) {
            QueuePage page = state.snapshotQueueAfter(
                    active.target().ship(), active.afterQueue(), remaining);
            active.addQueue(page.entries());
            active.advanceQueue(page.last(), page.exhausted());
            examined += page.entries().size();
        }
        if (active.complete()) {
            captureState = Optional.empty();
            lastSubmitted = Optional.of(active.target().ship());
            submitCapture(active);
        }
        return examined;
    }

    /** Applies writer acknowledgements and failures on the authoritative game thread. */
    public void drain(DamageState state, Consumer<Throwable> failureSink) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(failureSink, "failureSink");
        Completion completion;
        while ((completion = completions.poll()) != null) {
            writeInFlight = false;
            if (completion.failure() != null) {
                failureSink.accept(completion.failure());
            } else if (completion.target().deleted()) {
                state.acknowledgeRetired(Set.of(completion.target().ship()));
            } else {
                state.acknowledge(List.of(completion.snapshot().orElseThrow()));
            }
        }
    }

    /** Writes one final immutable current snapshot after queued writes and waits at shutdown. */
    public void flush(DamageState state, Consumer<Throwable> failureSink) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(failureSink, "failureSink");
        drain(state, failureSink);
        captureState = Optional.empty();
        List<DamageStateSnapshot> snapshots = state.snapshotDirty();
        Set<ShipKey> retired = state.retiredShips();
        Future<?> finalWrite = writer.submit(() -> {
            for (DamageStateSnapshot snapshot : snapshots) {
                store.save(snapshot);
            }
            for (ShipKey ship : retired) {
                store.delete(ship);
            }
        });
        writer.shutdown();
        try {
            finalWrite.get(30, TimeUnit.SECONDS);
            // Every ordinary write queued before finalWrite has completed now. Drain its
            // acknowledgement (or failure) before acknowledging the final snapshots so an
            // in-flight failure cannot disappear during shutdown. Generation matching in
            // DamageState keeps an older successful acknowledgement from clearing newer state.
            drain(state, failureSink);
            state.acknowledge(snapshots);
            state.acknowledgeRetired(retired);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failureSink.accept(interrupted);
        } catch (ExecutionException | TimeoutException failed) {
            failureSink.accept(failed);
            drain(state, failureSink);
        }
    }

    private void reject(PersistenceTarget target) {
        rejectedTarget = Optional.of(target);
        lastSubmitted = Optional.of(target.ship());
        completions.add(new Completion(
                target,
                Optional.empty(),
                new IllegalStateException("damage persistence capture for " + target.ship()
                        + " exceeds the configured " + maxCaptureRecords + "-record limit")));
    }

    private void submitCapture(CaptureState completed) {
        PersistenceTarget target = completed.target();
        writeInFlight = true;
        writer.execute(() -> {
            DamageStateSnapshot snapshot = null;
            Throwable failure = null;
            try {
                snapshot = target.snapshot(
                        completed.integrity(), completed.queue());
                store.save(snapshot);
            } catch (RuntimeException | Error thrown) {
                failure = thrown;
            }
            completions.add(new Completion(
                    target, Optional.ofNullable(snapshot), failure));
        });
    }

    private void submitDeletion(PersistenceTarget target) {
        lastSubmitted = Optional.of(target.ship());
        submit(target, Optional.empty(), () -> store.delete(target.ship()));
    }

    private void submit(PersistenceTarget target, Optional<DamageStateSnapshot> snapshot, Runnable write) {
        writeInFlight = true;
        writer.execute(() -> {
            Throwable failure = null;
            try {
                write.run();
            } catch (RuntimeException | Error thrown) {
                failure = thrown;
            }
            completions.add(new Completion(target, snapshot, failure));
        });
    }

    private static boolean sameGeneration(
            Optional<PersistenceTarget> candidate, PersistenceTarget target) {
        return candidate.filter(rejected -> rejected.ship().equals(target.ship())
                        && rejected.generation() == target.generation()
                        && rejected.deleted() == target.deleted())
                .isPresent();
    }

    private record Completion(
            PersistenceTarget target,
            Optional<DamageStateSnapshot> snapshot,
            Throwable failure) {
    }

    private static final class CaptureState {
        private final PersistenceTarget target;
        private final PageChain<DamageIntegrityEntry> integrity = new PageChain<>();
        private final PageChain<QueuedDamage> queue = new PageChain<>();
        private Optional<dev.voidcraft.model.space.BlockCell> afterIntegrity = Optional.empty();
        private OptionalLong afterQueue = OptionalLong.empty();
        private boolean integrityComplete;
        private boolean queueComplete;

        CaptureState(PersistenceTarget target) {
            this.target = target;
            integrityComplete = target.integrityCount() == 0;
            queueComplete = target.queueCount() == 0;
        }

        PersistenceTarget target() {
            return target;
        }

        List<DamageIntegrityEntry> integrity() {
            return integrity.flatten(target.integrityCount());
        }

        List<QueuedDamage> queue() {
            return queue.flatten(target.queueCount());
        }

        Optional<dev.voidcraft.model.space.BlockCell> afterIntegrity() {
            return afterIntegrity;
        }

        OptionalLong afterQueue() {
            return afterQueue;
        }

        boolean integrityComplete() {
            return integrityComplete;
        }

        boolean queueComplete() {
            return queueComplete;
        }

        boolean complete() {
            return integrityComplete && queueComplete;
        }

        void addIntegrity(List<DamageIntegrityEntry> entries) {
            integrity.add(entries);
        }

        void addQueue(List<QueuedDamage> entries) {
            queue.add(entries);
        }

        void advanceIntegrity(
                Optional<dev.voidcraft.model.space.BlockCell> last, boolean exhausted) {
            afterIntegrity = last;
            integrityComplete = exhausted;
        }

        void advanceQueue(OptionalLong last, boolean exhausted) {
            afterQueue = last;
            queueComplete = exhausted;
        }
    }

    /** Linked immutable pages avoid a growing-array copy on the authoritative thread. */
    private static final class PageChain<T> {
        private Page<T> first;
        private Page<T> last;
        private int size;

        void add(List<T> entries) {
            if (entries.isEmpty()) {
                return;
            }
            Page<T> page = new Page<>(List.copyOf(entries));
            if (last == null) {
                first = page;
            } else {
                last.next = page;
            }
            last = page;
            size = Math.addExact(size, entries.size());
        }

        List<T> flatten(int expectedSize) {
            if (size != expectedSize) {
                throw new IllegalStateException(
                        "captured damage page count does not match its target");
            }
            java.util.ArrayList<T> flattened = new java.util.ArrayList<>(expectedSize);
            for (Page<T> page = first; page != null; page = page.next) {
                flattened.addAll(page.entries);
            }
            return flattened;
        }
    }

    private static final class Page<T> {
        private final List<T> entries;
        private Page<T> next;

        Page(List<T> entries) {
            this.entries = entries;
        }
    }
}
