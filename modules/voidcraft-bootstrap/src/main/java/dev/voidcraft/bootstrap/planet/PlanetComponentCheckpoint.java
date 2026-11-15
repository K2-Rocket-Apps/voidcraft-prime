package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.component.ComponentRecordChunk;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentShipPersist;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.component.AsyncComponentPersistence;
import dev.voidcraft.persistence.component.ComponentCheckpointCodec;
import dev.voidcraft.persistence.component.ComponentCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Component participant, used only after the Ship API has acknowledged this request's lifecycle/identity fence.
 * The owning composition must resolve ownership before release. This participant alone cannot authorize a move.
 */
@CalledOn(ThreadRole.GAME)
final class PlanetComponentCheckpoint {
    private static final long STORAGE_NANOS = TimeUnit.SECONDS.toNanos(10);
    private final Thread owner = Thread.currentThread();
    private final ComponentRegistry registry;
    private final AsyncComponentPersistence persistence;
    private final ComponentCheckpointCodec codec;
    private final LongSupplier nanoTime;
    private Pending pending;

    record Capture(Progress progress, Optional<Checkpoint> checkpoint, int examined, Fault fault) { }

    PlanetComponentCheckpoint(ComponentRegistry registry, AsyncComponentPersistence persistence,
            LongSupplier nanoTime) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.codec = new ComponentCheckpointCodec(new ComponentCodec(registry.catalog()));
    }

    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Capture capture(Id id, ShipHandle handle, Optional<Checkpoint> retained, int cellBudget, TickStamp tick) {
        requireOwner();
        Objects.requireNonNull(id, "id"); Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(retained, "retained"); Objects.requireNonNull(tick, "tick");
        if (cellBudget < 0 || cellBudget > 128) {
            throw new IllegalArgumentException("invalid checkpoint cell budget");
        }
        if (handle.ship().reserved() || retained.filter(value -> !valid(value, handle)).isPresent()) {
            return refused(Fault.CONFLICT, 0);
        }
        if (pending == null) {
            int count = registry.countOf(handle.ship());
            if (count > ComponentCheckpointCodec.MAX_RECORDS) { return refused(Fault.CAPACITY, 0); }
            pending = new Pending(id, handle, retained, count, registry.liveVersion(handle.ship()));
            pending.barrier = job(() -> persistence.fenceForTransfer(id, handle.ship()));
        }
        Pending state = pending;
        if (!state.id.equals(id) || !state.handle.equals(handle) || !state.retained.equals(retained)) {
            return refused(Fault.CONFLICT, 0);
        }
        if (state.fault != Fault.NONE) { return refused(state.fault, 0); }
        if (registry.countOf(handle.ship()) != state.count
                || registry.liveVersion(handle.ship()) != state.liveVersion) { return fail(Fault.CONFLICT, 0); }
        if (!complete(state.barrier)) { return result(0); }
        int examined = 0;
        if (state.write == null) {
            if (retained.isPresent()) {
                state.write = job(() -> persistence.restoreTransferCheckpoint(id, handle.ship(), retained.orElseThrow(),
                        registry.nextKeyValue(), codec));
            } else {
                if (tick.tick() < state.tick) { return fail(Fault.CONFLICT, 0); }
                if (tick.tick() != state.tick) { state.tick = tick.tick(); state.examinedThisTick = 0; }
                int allowance = Math.min(cellBudget, 128 - state.examinedThisTick);
                if (allowance == 0) { return result(0); }
                var page = registry.snapshotRecordsAfter(handle.ship(), state.cursor, allowance);
                examined = page.examined();
                state.examinedThisTick += examined;
                state.captured += examined;
                state.chunks.add(new ComponentRecordChunk(page.matches()));
                state.cursor = page.lastExamined();
                if (!page.exhausted()) { return result(examined); }
                if (state.captured != state.count) { return fail(Fault.CONFLICT, examined); }
                var batch = registry.persistenceBatch(List.of(new ComponentShipPersist(handle.ship(),
                        handle.epoch().value(), false, state.chunks)));
                state.write = job(() -> persistence.retainTransferCheckpoint(id, batch, handle.epoch().value(), codec));
                state.chunks.clear();
            }
        }
        if (complete(state.write)) { state.checkpoint = state.write.future.join(); }
        return result(examined);
    }

    boolean releaseReady(Id id, ShipHandle handle) {
        requireOwner();
        return pending == null || pending.id.equals(id) && pending.handle.equals(handle)
                && pending.barrier != null && pending.barrier.future.isDone()
                && (pending.write == null || pending.write.future.isDone());
    }

    /** A failed/late write still has to finish before independently resolved ownership may drop its fence. */
    @CalledIn(TickPhase.P8_COMMIT)
    void release(Id id, ShipHandle handle) {
        requireOwner();
        if (pending == null) { return; }
        if (!releaseReady(id, handle)) {
            throw new IllegalStateException("component checkpoint still has an unresolved writer or another owner");
        }
        persistence.releaseTransferFence(id, handle.ship());
        pending = null;
    }

    private boolean complete(Job<?> job) {
        long end = job.future.isDone() ? job.completedAt : nanoTime.getAsLong();
        if (end - job.startedAt >= STORAGE_NANOS) { pending.fault = Fault.TIMEOUT; return false; }
        if (job.future.isCompletedExceptionally()) { pending.fault = Fault.UNREADABLE; return false; }
        return job.future.isDone();
    }

    private <T> Job<T> job(Supplier<CompletionStage<T>> submit) { return new Job<>(submit, nanoTime); }

    private Capture result(int examined) {
        if (pending.fault != Fault.NONE) { return refused(pending.fault, examined); }
        return new Capture(pending.checkpoint == null ? Progress.PENDING : Progress.READY,
                Optional.ofNullable(pending.checkpoint), examined, Fault.NONE);
    }

    private Capture fail(Fault fault, int examined) { pending.fault = fault; return refused(fault, examined); }

    private static Capture refused(Fault fault, int examined) {
        return new Capture(Progress.REFUSED, Optional.empty(), examined, fault);
    }

    private static boolean valid(Checkpoint retained, ShipHandle handle) {
        return retained.participant().equals("components") && retained.generation() > 0
                && retained.generation() <= handle.epoch().value()
                && retained.provenance().equals("components/" + handle.ship().value());
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("component capture requires game thread");
        }
    }

    private static final class Pending {
        final Id id;
        final ShipHandle handle;
        final Optional<Checkpoint> retained;
        final int count;
        final long liveVersion;
        final List<ComponentRecordChunk> chunks = new ArrayList<>();
        Optional<ComponentKey> cursor = Optional.empty();
        Job<Void> barrier;
        Job<Checkpoint> write;
        Checkpoint checkpoint;
        Fault fault = Fault.NONE;
        int captured;
        int examinedThisTick;
        long tick = -1;
        Pending(Id id, ShipHandle handle, Optional<Checkpoint> retained, int count, long liveVersion) {
            this.id = id; this.handle = handle; this.retained = retained; this.count = count;
            this.liveVersion = liveVersion;
        }
    }

    private static final class Job<T> {
        final long startedAt;
        volatile long completedAt;
        final CompletableFuture<T> future;
        Job(Supplier<CompletionStage<T>> submit, LongSupplier clock) {
            startedAt = clock.getAsLong();
            CompletionStage<T> work;
            try { work = submit.get(); }
            catch (RuntimeException failed) { work = CompletableFuture.failedFuture(failed); }
            future = work.handle((value, failure) -> {
                completedAt = clock.getAsLong();
                if (failure != null) { throw new CompletionException(failure); }
                return value;
            }).toCompletableFuture();
        }
    }
}
