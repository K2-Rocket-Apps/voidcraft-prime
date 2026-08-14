package dev.voidcraft.persistence.component;

import dev.voidcraft.domain.component.ComponentCursorPage;
import dev.voidcraft.domain.component.ComponentPersistBatch;
import dev.voidcraft.domain.component.ComponentPersistTarget;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentRecordChunk;
import dev.voidcraft.domain.component.ComponentShipPersist;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/** Bounded game-thread snapshot capture with serialized off-thread component file writes. */
@CalledOn(ThreadRole.GAME)
public final class AsyncComponentPersistence {

    public static final int DEFAULT_CAPTURE_BUDGET = 256;
    public static final int DEFAULT_MAX_CAPTURE_RECORDS = 262_144;

    private final ComponentPersister persister;
    private final int captureBudget;
    private final int maxCaptureRecords;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-component-writer");
        thread.setDaemon(true);
        return thread;
    });
    private final ConcurrentLinkedQueue<Completion> completions = new ConcurrentLinkedQueue<>();
    private Optional<CaptureState> captureState = Optional.empty();
    private Optional<ComponentPersistTarget> rejectedTarget = Optional.empty();
    private Optional<ShipKey> lastSubmitted = Optional.empty();
    private boolean writeInFlight;

    public AsyncComponentPersistence(ComponentStore store) {
        this(store, DEFAULT_CAPTURE_BUDGET, DEFAULT_MAX_CAPTURE_RECORDS);
    }

    public AsyncComponentPersistence(ComponentStore store, int captureBudget) {
        this(store, captureBudget, DEFAULT_MAX_CAPTURE_RECORDS);
    }

    AsyncComponentPersistence(ComponentStore store, int captureBudget, int maxCaptureRecords) {
        persister = new ComponentPersister(Objects.requireNonNull(store, "store"));
        if (captureBudget < 1) {
            throw new IllegalArgumentException("capture budget must be positive");
        }
        if (maxCaptureRecords < captureBudget) {
            throw new IllegalArgumentException(
                    "maximum captured records must be at least the per-call budget");
        }
        this.captureBudget = captureBudget;
        this.maxCaptureRecords = maxCaptureRecords;
    }

    /** Restores durable state before the first server tick. */
    public void loadAll(ComponentRegistry registry) {
        persister.loadAll(Objects.requireNonNull(registry, "registry"));
    }

    /**
     * Captures no more than the configured number of immutable records during one P10 call.
     *
     * @return the exact number of records examined by this call
     */
    public int capture(ComponentRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        if (writeInFlight) {
            return 0;
        }
        if (captureState.isEmpty()) {
            Optional<ComponentPersistTarget> selected =
                    registry.nextDirtyPersistenceTarget(lastSubmitted);
            if (selected.isEmpty()) {
                if (registry.catalogDirty()) {
                    submit(registry.persistenceBatch(List.of()));
                }
                return 0;
            }
            ComponentPersistTarget target = selected.orElseThrow();
            if (sameGeneration(rejectedTarget, target)) {
                lastSubmitted = Optional.of(target.ship());
                return 0;
            }
            if (rejectedTarget.filter(rejected -> rejected.ship().equals(target.ship())).isPresent()) {
                rejectedTarget = Optional.empty();
            }
            if (target.deleted()) {
                submitDeletion(registry, target);
                return 0;
            }
            captureState = Optional.of(new CaptureState(target));
        }

        CaptureState active = captureState.orElseThrow();
        Optional<ComponentPersistTarget> current = registry.persistenceTarget(active.target().ship());
        if (current.isEmpty()) {
            captureState = Optional.empty();
            return 0;
        }
        ComponentPersistTarget latest = current.orElseThrow();
        if (latest.deleted()) {
            captureState = Optional.empty();
            submitDeletion(registry, latest);
            return 0;
        }
        if (latest.generation() != active.target().generation()) {
            active = new CaptureState(latest);
            captureState = Optional.of(active);
        }

        ComponentCursorPage page = registry.snapshotRecordsAfter(
                active.target().ship(), active.after(), captureBudget);
        if (active.recordCount() + page.matches().size() > maxCaptureRecords) {
            captureState = Optional.empty();
            rejectedTarget = Optional.of(active.target());
            lastSubmitted = Optional.of(active.target().ship());
            completions.add(new Completion(
                    registry.persistenceBatch(List.of()),
                    new IllegalStateException("component persistence capture for "
                            + active.target().ship()
                            + " exceeds the configured "
                            + maxCaptureRecords
                            + "-record limit")));
            return page.examined();
        }
        if (!page.matches().isEmpty()) {
            active.addChunk(page.matches());
        }
        page.lastExamined().ifPresent(active::advanceTo);
        if (page.exhausted()) {
            ComponentShipPersist ship = new ComponentShipPersist(
                    active.target().ship(),
                    active.target().generation(),
                    false,
                    active.chunks());
            captureState = Optional.empty();
            lastSubmitted = Optional.of(ship.ship());
            submit(registry.persistenceBatch(List.of(ship)));
        }
        return page.examined();
    }

    /** Applies write acknowledgements back on the authoritative game thread. */
    public void drain(ComponentRegistry registry, Consumer<Throwable> failureSink) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(failureSink, "failureSink");
        Completion completion;
        while ((completion = completions.poll()) != null) {
            writeInFlight = false;
            if (completion.failure() == null) {
                registry.acknowledge(completion.batch());
            } else {
                failureSink.accept(completion.failure());
            }
        }
    }

    /** Serializes one final current snapshot after earlier writes and waits during shutdown. */
    public void flush(ComponentRegistry registry, Consumer<Throwable> failureSink) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(failureSink, "failureSink");
        captureState = Optional.empty();
        Optional<ComponentPersistBatch> snapshot = registry.snapshotDirty();
        Future<?> finalWrite = writer.submit(() -> snapshot.ifPresent(persister::saveBatch));
        writer.shutdown();
        try {
            finalWrite.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failureSink.accept(interrupted);
        } catch (ExecutionException | TimeoutException failed) {
            failureSink.accept(failed);
        }
    }

    private void submitDeletion(ComponentRegistry registry, ComponentPersistTarget target) {
        ComponentShipPersist ship = new ComponentShipPersist(
                target.ship(), target.generation(), true, List.of());
        lastSubmitted = Optional.of(target.ship());
        submit(registry.persistenceBatch(List.of(ship)));
    }

    private void submit(ComponentPersistBatch batch) {
        writeInFlight = true;
        writer.execute(() -> {
            Throwable failure = null;
            try {
                persister.saveBatch(batch);
            } catch (RuntimeException | Error thrown) {
                failure = thrown;
            }
            completions.add(new Completion(batch, failure));
        });
    }

    private static boolean sameGeneration(
            Optional<ComponentPersistTarget> candidate, ComponentPersistTarget target) {
        return candidate.filter(rejected -> rejected.ship().equals(target.ship())
                        && rejected.generation() == target.generation())
                .isPresent();
    }

    private record Completion(ComponentPersistBatch batch, Throwable failure) {
    }

    private static final class CaptureState {
        private final ComponentPersistTarget target;
        private final List<ComponentRecordChunk> chunks = new ArrayList<>();
        private Optional<ComponentKey> after = Optional.empty();
        private int recordCount;

        CaptureState(ComponentPersistTarget target) {
            this.target = target;
        }

        ComponentPersistTarget target() {
            return target;
        }

        List<ComponentRecordChunk> chunks() {
            return List.copyOf(chunks);
        }

        Optional<ComponentKey> after() {
            return after;
        }

        int recordCount() {
            return recordCount;
        }

        void addChunk(List<ComponentRecord> records) {
            chunks.add(new ComponentRecordChunk(records));
            recordCount += records.size();
        }

        void advanceTo(ComponentKey key) {
            after = Optional.of(key);
        }
    }
}
