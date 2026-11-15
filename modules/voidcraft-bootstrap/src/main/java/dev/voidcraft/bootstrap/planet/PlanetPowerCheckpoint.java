package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.power.PowerAllocationCapture;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerGraphCapture;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.power.PowerAllocationPersister;
import dev.voidcraft.persistence.power.PowerCheckpointCodec;
import dev.voidcraft.persistence.power.PowerPersister;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Graph and allocation participants after the actual Ship API lifecycle fence. No live values cross to storage.
 * The owning composition must prove ownership before release; this helper cannot authorize a native move.
 */
@CalledOn(ThreadRole.GAME)
final class PlanetPowerCheckpoint {
    private static final long STORAGE_NANOS = TimeUnit.SECONDS.toNanos(10);
    private final Thread owner = Thread.currentThread();
    private final PowerNetworkSystem power;
    private final PowerAllocationSystem allocation;
    private final PowerPersister powerPersister;
    private final PowerAllocationPersister allocationPersister;
    private final LongSupplier nanoTime;
    private final PowerCheckpointCodec codec = new PowerCheckpointCodec();
    private Pending pending;

    record Capture(Progress progress, List<Checkpoint> checkpoints, int examined, Fault fault) {
        Capture { checkpoints = List.copyOf(checkpoints); }
    }

    PlanetPowerCheckpoint(PowerNetworkSystem power, PowerAllocationSystem allocation,
            PowerPersister powerPersister, PowerAllocationPersister allocationPersister, LongSupplier nanoTime) {
        this.power = Objects.requireNonNull(power, "power");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.powerPersister = Objects.requireNonNull(powerPersister, "powerPersister");
        this.allocationPersister = Objects.requireNonNull(allocationPersister, "allocationPersister");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Capture capture(Id id, ShipHandle handle, List<Checkpoint> retained, int budget, TickStamp tick) {
        requireOwner();
        Objects.requireNonNull(id, "id"); Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(retained, "retained"); Objects.requireNonNull(tick, "tick");
        if (budget < 0 || budget > 128) { throw new IllegalArgumentException("invalid power checkpoint budget"); }
        if (handle.ship().reserved() || !validRetained(retained, handle)) { return refused(Fault.CONFLICT, 0); }
        var ordered = retained.stream().sorted(Comparator.comparing(Checkpoint::participant)).toList();
        if (pending == null) {
            var graph = power.captureForPersist(handle.ship());
            var energy = allocation.captureForPersist(handle.ship());
            if (graph.isEmpty() || energy.isEmpty()) { return refused(Fault.UNKNOWN, 0); }
            if (ordered.isEmpty() && 96L + graph.orElseThrow().size() * 29L + energy.orElseThrow().size() * 9L
                    > PlanetTransfer.MAX_BUNDLE_BYTES) { return refused(Fault.CAPACITY, 0); }
            pending = new Pending(id, handle, ordered, graph.orElseThrow(), energy.orElseThrow());
            Pending state = pending;
            state.graphBarrier = job(() -> {
                var stage = powerPersister.fenceForTransfer(id, handle.ship());
                state.graphHeld = true; return stage;
            });
            state.allocationBarrier = job(() -> {
                var stage = allocationPersister.fenceForTransfer(id, handle.ship());
                state.allocationHeld = true; return stage;
            });
        }
        Pending state = pending;
        if (!state.id.equals(id) || !state.handle.equals(handle) || !state.retained.equals(ordered)) {
            return refused(Fault.CONFLICT, 0);
        }
        if (state.fault != Fault.NONE) { return refused(state.fault, 0); }
        if (!state.graph.valid() || !state.energy.valid() || tick.tick() < state.tick) {
            return fail(Fault.CONFLICT, 0);
        }
        if (tick.tick() != state.tick) { state.tick = tick.tick(); state.examinedThisTick = 0; }
        // Poll both jobs even if one is unfinished, so either job's deadline/failure is observed promptly.
        boolean graphReady = complete(state.graphBarrier);
        boolean allocationReady = complete(state.allocationBarrier);
        if (!graphReady || !allocationReady) { return result(0); }
        int examined = 0;
        if (state.graphWrite == null) {
            if (ordered.isEmpty()) {
                int remaining = Math.min(budget, 128 - state.examinedThisTick);
                if (remaining > 0 && !state.graph.exhausted()) {
                    var page = state.graph.next(remaining);
                    state.graphPages.add(page);
                    examined += page.examined(); remaining -= page.examined();
                    state.bytes += 29L * page.nodes().size() + 30L * page.edges().size();
                }
                if (remaining > 0 && state.graph.exhausted() && !state.energy.exhausted()) {
                    var page = state.energy.next(remaining);
                    state.energyPages.add(page);
                    examined += page.examined();
                    state.bytes += 12L * page.storedEnergy().size() + 9L * page.priorities().size();
                }
                state.examinedThisTick += examined;
                if (state.bytes > PlanetTransfer.MAX_BUNDLE_BYTES) { return fail(Fault.CAPACITY, examined); }
                if (!state.graph.exhausted() || !state.energy.exhausted()) { return result(examined); }
                var graph = new PowerCheckpointCodec.Graph(handle.ship(), state.graph.version(),
                        state.graph.nodeMint(), state.graph.edgeMint(), state.graphPages);
                var energy = new PowerCheckpointCodec.Allocation(handle.ship(), state.energyPages);
                state.graphWrite = job(() -> powerPersister.retainTransferCheckpoint(
                        id, graph, handle.epoch().value(), codec));
                state.allocationWrite = job(() -> allocationPersister.retainTransferCheckpoint(
                        id, energy, handle.epoch().value(), codec));
                state.graphPages.clear(); state.energyPages.clear();
            } else {
                long nodeFloor = state.graph.nodeMint();
                long edgeFloor = state.graph.edgeMint();
                state.graphWrite = job(() -> powerPersister.restoreTransferCheckpoint(
                        id, handle.ship(), ordered.get(0), nodeFloor, edgeFloor, codec));
                state.allocationWrite = job(() -> allocationPersister.restoreTransferCheckpoint(
                        id, handle.ship(), ordered.get(1), codec));
            }
        }
        if (complete(state.graphWrite)) { state.graphCheckpoint = state.graphWrite.future.join(); }
        if (complete(state.allocationWrite)) { state.allocationCheckpoint = state.allocationWrite.future.join(); }
        return result(examined);
    }

    boolean releaseReady(Id id, ShipHandle handle) {
        requireOwner();
        return pending == null || pending.id.equals(id) && pending.handle.equals(handle)
                && done(pending.graphBarrier) && done(pending.allocationBarrier)
                && done(pending.graphWrite) && done(pending.allocationWrite);
    }

    @CalledIn(TickPhase.P8_COMMIT)
    void release(Id id, ShipHandle handle) {
        requireOwner();
        if (pending == null) { return; }
        Pending state = pending;
        if (!releaseReady(id, handle)) {
            throw new IllegalStateException("power checkpoint still has an unresolved writer or another owner");
        }
        if (state.graphHeld) { powerPersister.releaseTransferFence(id, handle.ship()); }
        if (state.allocationHeld) { allocationPersister.releaseTransferFence(id, handle.ship()); }
        pending = null;
    }

    private Capture result(int examined) {
        if (pending.fault != Fault.NONE) { return refused(pending.fault, examined); }
        if (pending.graphCheckpoint == null || pending.allocationCheckpoint == null) {
            return new Capture(Progress.PENDING, List.of(), examined, Fault.NONE);
        }
        return new Capture(Progress.READY, List.of(pending.graphCheckpoint, pending.allocationCheckpoint),
                examined, Fault.NONE);
    }

    private Capture fail(Fault fault, int examined) { pending.fault = fault; return refused(fault, examined); }
    private static Capture refused(Fault fault, int examined) {
        return new Capture(Progress.REFUSED, List.of(), examined, fault);
    }

    private boolean complete(Job<?> job) {
        long end = job.future.isDone() ? job.completedAt : nanoTime.getAsLong();
        if (end - job.startedAt >= STORAGE_NANOS) { pending.fault = Fault.TIMEOUT; return false; }
        if (job.future.isCompletedExceptionally()) { pending.fault = Fault.UNREADABLE; return false; }
        return job.future.isDone();
    }

    private static boolean done(Job<?> job) { return job == null || job.future.isDone(); }
    private <T> Job<T> job(Supplier<CompletionStage<T>> work) { return new Job<>(work, nanoTime); }

    private static boolean validRetained(List<Checkpoint> retained, ShipHandle handle) {
        if (retained.isEmpty()) { return true; }
        if (retained.size() != 2 || retained.stream().map(Checkpoint::participant).distinct().count() != 2) {
            return false;
        }
        long bytes = 0;
        for (var value : retained) {
            if (!value.participant().equals("power") && !value.participant().equals("power-alloc")
                    || value.generation() <= 0 || value.generation() > handle.epoch().value()
                    || !value.provenance().equals(value.participant() + "/" + handle.ship().value())) { return false; }
            bytes += value.payload().size();
        }
        return bytes <= PlanetTransfer.MAX_BUNDLE_BYTES;
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("power checkpoint requires game thread");
        }
    }

    private static final class Pending {
        final Id id;
        final ShipHandle handle;
        final List<Checkpoint> retained;
        final PowerGraphCapture graph;
        final PowerAllocationCapture energy;
        final List<PowerGraphCapture.Page> graphPages = new ArrayList<>();
        final List<PowerAllocationCapture.Page> energyPages = new ArrayList<>();
        Job<Void> graphBarrier;
        Job<Void> allocationBarrier;
        Job<Checkpoint> graphWrite;
        Job<Checkpoint> allocationWrite;
        Checkpoint graphCheckpoint;
        Checkpoint allocationCheckpoint;
        boolean graphHeld;
        boolean allocationHeld;
        Fault fault = Fault.NONE;
        long bytes = 96;
        long tick = -1;
        int examinedThisTick;
        Pending(Id id, ShipHandle handle, List<Checkpoint> retained, PowerGraphCapture graph,
                PowerAllocationCapture energy) {
            this.id = id; this.handle = handle; this.retained = retained; this.graph = graph; this.energy = energy;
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
