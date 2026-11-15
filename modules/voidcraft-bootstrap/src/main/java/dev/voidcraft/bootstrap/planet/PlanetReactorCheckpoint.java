package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.power.ReactorCapture;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.power.ReactorCheckpointCodec;
import dev.voidcraft.persistence.power.ReactorPersister;
import dev.voidcraft.persistence.power.UnsupportedPowerSchemaException;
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
 * Paged retention after the composition proves the lifecycle fence and checks pre-fence pending thermal intents.
 * Retaining network-keyed counters does not prove their mapping after recovery. The composition must prove that
 * mapping or refuse this participant before movement, and independently resolve ownership before releasing it.
 */
@CalledOn(ThreadRole.GAME)
final class PlanetReactorCheckpoint {
    private static final long STORAGE_NANOS = TimeUnit.SECONDS.toNanos(10);
    private final Thread owner = Thread.currentThread();
    private final ReactorThermalSystem system;
    private final ReactorPersister persistence;
    private final ReactorCheckpointCodec codec = new ReactorCheckpointCodec();
    private final LongSupplier nanoTime;
    private Pending pending;

    record Capture(Progress progress, Optional<Checkpoint> checkpoint, int examined, Fault fault) { }

    PlanetReactorCheckpoint(ReactorThermalSystem system, ReactorPersister persistence, LongSupplier nanoTime) {
        this.system = Objects.requireNonNull(system, "system");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Capture capture(Id id, ShipHandle handle, Optional<Checkpoint> retained, int budget, TickStamp tick) {
        requireOwner();
        Objects.requireNonNull(id, "id"); Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(retained, "retained"); Objects.requireNonNull(tick, "tick");
        if (budget < 0 || budget > 128) { throw new IllegalArgumentException("invalid reactor capture budget"); }
        if (handle.ship().reserved() || retained.filter(value -> !valid(value, handle)).isPresent()) {
            return refused(Fault.CONFLICT, 0);
        }
        if (pending == null) {
            if (budget == 0) { return new Capture(Progress.PENDING, Optional.empty(), 0, Fault.NONE); }
            var cursor = system.captureForPersist(handle.ship());
            if (cursor.isEmpty()) { return refused(Fault.UNKNOWN, 0); }
            if (retained.isEmpty() && 40L + 12L * cursor.orElseThrow().size() > ReactorCheckpointCodec.MAX_BYTES) {
                return refused(Fault.CAPACITY, 0);
            }
            pending = new Pending(id, handle, retained, cursor.orElseThrow());
            Pending state = pending;
            state.barrier = job(() -> {
                var held = persistence.fenceForTransfer(id, handle.ship());
                state.held = true; return held;
            });
        }
        Pending state = pending;
        if (!state.id.equals(id) || !state.handle.equals(handle) || !state.retained.equals(retained)) {
            return refused(Fault.CONFLICT, 0);
        }
        if (state.fault != Fault.NONE) { return refused(state.fault, 0); }
        if (!state.cursor.valid() || tick.tick() < state.tick) { return fail(Fault.CONFLICT, 0); }
        if (tick.tick() != state.tick) { state.tick = tick.tick(); state.examinedThisTick = 0; }
        if (!complete(state.barrier)) { return result(0); }
        int examined = 0;
        if (state.write == null) {
            if (retained.isPresent()) {
                state.write = job(() -> persistence.restoreTransferCheckpoint(
                        id, handle.ship(), retained.orElseThrow(), codec));
            } else {
                int allowance = Math.min(budget, 128 - state.examinedThisTick);
                if (allowance > 0 && !state.cursor.exhausted()) {
                    var page = state.cursor.next(allowance);
                    state.pages.add(page);
                    examined = page.examined(); state.examinedThisTick += examined;
                    state.bytes += 37L * page.reactors().size()
                            + 12L * page.breakerStress().size() + 12L * page.unprotectedTicks().size();
                }
                if (state.bytes > ReactorCheckpointCodec.MAX_BYTES) { return fail(Fault.CAPACITY, examined); }
                if (!state.cursor.exhausted()) { return result(examined); }
                var captured = new ReactorCheckpointCodec.Captured(handle.ship(), state.pages);
                state.write = job(() -> persistence.retainTransferCheckpoint(
                        id, captured, handle.epoch().value(), codec));
                state.pages.clear();
            }
        }
        if (complete(state.write)) { state.checkpoint = state.write.future.join(); }
        return result(examined);
    }

    boolean releaseReady(Id id, ShipHandle handle) {
        requireOwner();
        return pending == null || pending.id.equals(id) && pending.handle.equals(handle)
                && pending.barrier.future.isDone() && (pending.write == null || pending.write.future.isDone());
    }

    @CalledIn(TickPhase.P8_COMMIT)
    void release(Id id, ShipHandle handle) {
        requireOwner();
        if (pending == null) { return; }
        Pending state = pending;
        if (!state.id.equals(id) || !state.handle.equals(handle) || !state.barrier.future.isDone()
                || state.write != null && !state.write.future.isDone()) {
            throw new IllegalStateException("reactor checkpoint still has an unresolved writer or another owner");
        }
        if (state.held) { persistence.releaseTransferFence(id, handle.ship()); }
        pending = null;
    }

    private boolean complete(Job<?> job) {
        long end = job.future.isDone() ? job.completedAt : nanoTime.getAsLong();
        if (end - job.startedAt >= STORAGE_NANOS) { pending.fault = Fault.TIMEOUT; return false; }
        if (job.future.isCompletedExceptionally()) {
            try { job.future.join(); }
            catch (CompletionException failure) {
                Throwable cause = failure;
                while (cause instanceof CompletionException && cause.getCause() != null) { cause = cause.getCause(); }
                pending.fault = cause instanceof UnsupportedPowerSchemaException
                        ? Fault.UNSUPPORTED_SCHEMA : Fault.UNREADABLE;
            }
            return false;
        }
        return job.future.isDone();
    }

    private Capture result(int examined) {
        if (pending.fault != Fault.NONE) { return refused(pending.fault, examined); }
        return new Capture(pending.checkpoint == null ? Progress.PENDING : Progress.READY,
                Optional.ofNullable(pending.checkpoint), examined, Fault.NONE);
    }
    private Capture fail(Fault fault, int examined) { pending.fault = fault; return refused(fault, examined); }
    private static Capture refused(Fault fault, int examined) {
        return new Capture(Progress.REFUSED, Optional.empty(), examined, fault);
    }
    private <T> Job<T> job(Supplier<CompletionStage<T>> work) { return new Job<>(work, nanoTime); }

    private static boolean valid(Checkpoint checkpoint, ShipHandle handle) {
        return checkpoint.participant().equals("reactor") && checkpoint.generation() > 0
                && checkpoint.generation() <= handle.epoch().value()
                && checkpoint.provenance().equals("reactor/" + handle.ship().value())
                && checkpoint.payload().size() <= ReactorCheckpointCodec.MAX_BYTES;
    }
    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("reactor capture requires game thread");
        }
    }

    private static final class Pending {
        final Id id;
        final ShipHandle handle;
        final Optional<Checkpoint> retained;
        final ReactorCapture cursor;
        final List<ReactorCapture.Page> pages = new ArrayList<>();
        long tick = -1;
        long bytes = 40;
        int examinedThisTick;
        boolean held;
        Job<Void> barrier;
        Job<Checkpoint> write;
        Checkpoint checkpoint;
        Fault fault = Fault.NONE;
        Pending(Id id, ShipHandle handle, Optional<Checkpoint> retained, ReactorCapture cursor) {
            this.id = id; this.handle = handle; this.retained = retained; this.cursor = cursor;
        }
    }

    private static final class Job<T> {
        final long startedAt;
        volatile long completedAt;
        final CompletableFuture<T> future;
        Job(Supplier<CompletionStage<T>> work, LongSupplier clock) {
            startedAt = clock.getAsLong();
            CompletionStage<T> stage;
            try { stage = work.get(); }
            catch (RuntimeException failure) { stage = CompletableFuture.failedFuture(failure); }
            future = stage.handle((value, failure) -> {
                completedAt = clock.getAsLong();
                if (failure != null) { throw new CompletionException(failure); }
                return value;
            }).toCompletableFuture();
        }
    }
}
