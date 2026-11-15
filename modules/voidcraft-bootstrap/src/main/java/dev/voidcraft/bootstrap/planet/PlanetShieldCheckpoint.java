package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.shield.ShieldCheckpointCodec;
import dev.voidcraft.persistence.shield.ShieldPersister;
import dev.voidcraft.persistence.shield.UnsupportedShieldSchemaException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Retains one published immutable bank after the surrounding composition proves the Ship API lifecycle fence.
 * The composition must keep proving that fence and resolve ownership independently before releasing this writer.
 * A completed file write alone does not authorize a move or live-state restoration.
 */
@CalledOn(ThreadRole.GAME)
final class PlanetShieldCheckpoint {
    private static final long STORAGE_NANOS = TimeUnit.SECONDS.toNanos(10);
    private final Thread owner = Thread.currentThread();
    private final ShieldSystem system;
    private final ShieldPersister persistence;
    private final ShieldCheckpointCodec codec = new ShieldCheckpointCodec();
    private final LongSupplier nanoTime;
    private Pending pending;

    record Capture(Progress progress, Optional<Checkpoint> checkpoint, int examined, Fault fault) { }

    PlanetShieldCheckpoint(ShieldSystem system, ShieldPersister persistence, LongSupplier nanoTime) {
        this.system = Objects.requireNonNull(system, "system");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Capture capture(Id id, ShipHandle handle, Optional<Checkpoint> retained, int budget, TickStamp tick) {
        requireOwner();
        Objects.requireNonNull(id, "id"); Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(retained, "retained"); Objects.requireNonNull(tick, "tick");
        if (budget < 0 || budget > 128) { throw new IllegalArgumentException("invalid shield capture budget"); }
        if (handle.ship().reserved() || retained.filter(value -> !valid(value, handle)).isPresent()) {
            return refused(Fault.CONFLICT, 0);
        }
        int examined = 0;
        if (pending == null) {
            if (budget == 0) { return new Capture(Progress.PENDING, Optional.empty(), 0, Fault.NONE); }
            var snapshot = system.snapshot(handle.ship()).value();
            if (snapshot.isEmpty()) { return refused(Fault.UNKNOWN, 0); }
            // One map lookup retains an already-owned immutable value. No emitter list is walked or copied here.
            pending = new Pending(id, handle, retained, snapshot.orElseThrow(), tick.tick());
            Pending state = pending;
            examined = 1;
            state.barrier = job(() -> {
                var held = persistence.fenceForTransfer(id, handle.ship());
                state.held = true;
                return held;
            });
        }
        Pending state = pending;
        if (!state.id.equals(id) || !state.handle.equals(handle) || !state.retained.equals(retained)) {
            return refused(Fault.CONFLICT, 0);
        }
        if (state.fault != Fault.NONE) { return refused(state.fault, 0); }
        if (tick.tick() < state.tick || system.snapshot(handle.ship()).value().orElse(null) != state.snapshot) {
            return fail(Fault.CONFLICT, examined);
        }
        state.tick = tick.tick();
        if (!complete(state.barrier)) { return result(examined); }
        if (state.write == null) {
            state.write = retained.isPresent()
                    ? job(() -> persistence.restoreTransferCheckpoint(id, handle.ship(), retained.orElseThrow(), codec))
                    : job(() -> persistence.retainTransferCheckpoint(
                            id, state.snapshot, handle.epoch().value(), codec));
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
            throw new IllegalStateException("shield checkpoint still has an unresolved writer or another owner");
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
                pending.fault = cause instanceof UnsupportedShieldSchemaException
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
        return checkpoint.participant().equals("shields") && checkpoint.generation() > 0
                && checkpoint.generation() <= handle.epoch().value()
                && checkpoint.provenance().equals("shields/" + handle.ship().value())
                && checkpoint.payload().size() <= ShieldCheckpointCodec.MAX_BYTES;
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("shield capture requires game thread"); }
    }

    private static final class Pending {
        final Id id;
        final ShipHandle handle;
        final Optional<Checkpoint> retained;
        final ShieldBankSnapshot snapshot;
        long tick;
        boolean held;
        Job<Void> barrier;
        Job<Checkpoint> write;
        Checkpoint checkpoint;
        Fault fault = Fault.NONE;
        Pending(Id id, ShipHandle handle, Optional<Checkpoint> retained, ShieldBankSnapshot snapshot, long tick) {
            this.id = id; this.handle = handle; this.retained = retained; this.snapshot = snapshot; this.tick = tick;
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
