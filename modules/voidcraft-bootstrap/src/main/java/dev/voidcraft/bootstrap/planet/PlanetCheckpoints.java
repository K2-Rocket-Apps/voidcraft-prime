package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.ship.ShipCheckpointPort;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * One fenced ship's supported checkpoint participants. The caller must first admit every other persisted system
 * and pending gameplay intent, and later prove native/storage/passenger ownership. READY here proves retained
 * payloads and ordered participant writes only; it is not authority to move, install live state, or resume a ship.
 */
@CalledOn(ThreadRole.GAME)
final class PlanetCheckpoints {
    private static final long STORAGE_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final List<String> STEPS = List.of("components", "power", "shields", "combat-status", "reactor");
    private final Thread owner = Thread.currentThread();
    private final ShipCheckpointPort identity;
    private final PlanetComponentCheckpoint components;
    private final PlanetPowerCheckpoint power;
    private final PlanetShieldCheckpoint shields;
    private final PlanetCombatCheckpoint combat;
    private final PlanetReactorCheckpoint reactor;
    private final PlanetCheckpointBundle validator;
    private final Executor writer;
    private final LongSupplier nanoTime;
    private Pending pending;

    record Capture(Progress progress, List<Checkpoint> checkpoints, int examined, Fault fault, String participant) {
        Capture { checkpoints = List.copyOf(checkpoints); }
    }
    private record Step(Progress progress, List<Checkpoint> checkpoints, int examined, Fault fault) { }

    PlanetCheckpoints(ShipCheckpointPort identity, PlanetComponentCheckpoint components, PlanetPowerCheckpoint power,
            PlanetShieldCheckpoint shields, PlanetCombatCheckpoint combat, PlanetReactorCheckpoint reactor,
            PlanetCheckpointBundle validator, Executor writer, LongSupplier nanoTime) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.combat = Objects.requireNonNull(combat, "combat");
        this.reactor = Objects.requireNonNull(reactor, "reactor");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Capture capture(Id id, ShipHandle handle, String binding, List<Checkpoint> retained, int budget, TickStamp tick) {
        requireOwner();
        Objects.requireNonNull(id, "id"); Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(binding, "binding"); Objects.requireNonNull(retained, "retained");
        Objects.requireNonNull(tick, "tick");
        if (budget < 0 || budget > 128) { throw new IllegalArgumentException("invalid checkpoint budget"); }
        if (handle.ship().reserved()) { return refused(Fault.CONFLICT, "identity", 0); }
        if (retained.size() > PlanetTransfer.MAX_CHECKPOINTS) { return refused(Fault.CAPACITY, "bundle", 0); }
        if (pending == null) {
            if (budget == 0) { return waiting(0); }
            pending = new Pending(id, handle, binding, retained);
            if (!retained.isEmpty()) {
                pending.originalValidation = validate(new PlanetCheckpointBundle.Bundle(handle, binding, retained));
            }
        }
        Pending state = pending;
        if (!state.id.equals(id) || !state.handle.equals(handle) || !state.binding.equals(binding)
                || !state.retained.equals(retained)) { return refused(Fault.CONFLICT, "bundle", 0); }
        if (state.fault != Fault.NONE) { return refused(state.fault, state.failedParticipant, 0); }
        if (tick.tick() < state.tick) { return fail(Fault.CONFLICT, "bundle", 0); }
        if (tick.tick() != state.tick) { state.tick = tick.tick(); state.examinedThisTick = 0; }
        if (state.originalValidation != null && !complete(state.originalValidation)) { return result(0); }

        int examined = 0;
        int allowance = Math.min(budget, 128 - state.examinedThisTick);
        if (!state.identityStarted) {
            if (allowance == 0) { return result(0); }
            state.identityStarted = true;
            examined++; state.examinedThisTick++;
        }
        // Always re-prove the actual native lifecycle fence, including while another writer is pending or ready.
        ShipCheckpointPort.Capture identityResult;
        try { identityResult = identity.capture(id, handle, state.original("identity")); }
        catch (RuntimeException failed) { return fail(Fault.UNREADABLE, "identity", examined); }
        if (!identityResult.request().equals(id) || !identityResult.handle().equals(handle)) {
            return fail(Fault.CONFLICT, "identity", examined);
        }
        if (identityResult.progress() == Progress.REFUSED) {
            return fail(identityResult.fault(), "identity", examined);
        }
        if (identityResult.progress() != Progress.READY) {
            return state.captured.containsKey("identity")
                    ? fail(Fault.CONFLICT, "identity", examined) : result(examined);
        }
        if (!retain(identityResult.checkpoint().orElseThrow())) { return result(examined); }

        for (int step = 0; step < STEPS.size(); step++) {
            boolean completed = step < state.completedSteps;
            allowance = completed ? 0 : Math.min(budget - examined, 128 - state.examinedThisTick);
            if (!completed && step >= state.startedSteps && allowance == 0) { return result(examined); }
            state.startedSteps = Math.max(state.startedSteps, step + 1);
            Step captured;
            try { captured = step(step, state, allowance, tick); }
            catch (RuntimeException failed) { return fail(Fault.UNREADABLE, STEPS.get(step), examined); }
            if (captured.examined() < 0 || captured.examined() > allowance) {
                return fail(Fault.CAPACITY, STEPS.get(step), examined);
            }
            examined += captured.examined(); state.examinedThisTick += captured.examined();
            if (captured.progress() == Progress.REFUSED) { return fail(captured.fault(), STEPS.get(step), examined); }
            if (captured.progress() != Progress.READY) {
                return completed ? fail(Fault.CONFLICT, STEPS.get(step), examined) : result(examined);
            }
            for (var checkpoint : captured.checkpoints()) {
                if (!retain(checkpoint)) { return result(examined); }
            }
            state.completedSteps = Math.max(state.completedSteps, step + 1);
        }
        if (state.finalValidation == null) {
            state.finalValidation = validate(new PlanetCheckpointBundle.Bundle(handle, binding,
                    List.copyOf(state.captured.values())));
        }
        if (complete(state.finalValidation)) { state.ready = true; }
        return result(examined);
    }

    @CalledIn(TickPhase.P8_COMMIT)
    void release(Id id, ShipHandle handle) {
        requireOwner();
        if (pending == null) { return; }
        // All readiness checks precede every mutation; a late validator or participant cannot partially drop fences.
        if (!pending.id.equals(id) || !pending.handle.equals(handle)
                || !done(pending.originalValidation) || !done(pending.finalValidation)
                || !identity.releaseReady(id, handle) || !components.releaseReady(id, handle)
                || !power.releaseReady(id, handle) || !shields.releaseReady(id, handle)
                || !combat.releaseReady(id, handle) || !reactor.releaseReady(id, handle)) {
            throw new IllegalStateException("checkpoint ownership or writers are not ready for release");
        }
        components.release(id, handle); power.release(id, handle); shields.release(id, handle);
        combat.release(id, handle); reactor.release(id, handle); identity.release(id, handle);
        pending = null;
    }

    private Step step(int step, Pending state, int allowance, TickStamp tick) {
        return switch (step) {
            case 0 -> {
                var value = components.capture(state.id, state.handle, state.original("components"), allowance, tick);
                yield one(value.progress(), value.checkpoint(), value.examined(), value.fault());
            }
            case 1 -> {
                var originals = state.retained.stream()
                        .filter(value -> value.participant().equals("power")
                                || value.participant().equals("power-alloc"))
                        .toList();
                var value = power.capture(state.id, state.handle, originals, allowance, tick);
                yield new Step(value.progress(), value.checkpoints(), value.examined(), value.fault());
            }
            case 2 -> {
                var value = shields.capture(state.id, state.handle, state.original("shields"), allowance, tick);
                yield one(value.progress(), value.checkpoint(), value.examined(), value.fault());
            }
            case 3 -> {
                var value = combat.capture(state.id, state.handle, state.original("combat-status"), allowance, tick);
                yield one(value.progress(), value.checkpoint(), value.examined(), value.fault());
            }
            case 4 -> {
                var value = reactor.capture(state.id, state.handle, state.original("reactor"), allowance, tick);
                yield one(value.progress(), value.checkpoint(), value.examined(), value.fault());
            }
            default -> throw new IllegalArgumentException("unknown checkpoint step");
        };
    }
    private static Step one(Progress progress, Optional<Checkpoint> checkpoint, int examined, Fault fault) {
        return new Step(progress, checkpoint.map(List::of).orElseGet(List::of), examined, fault);
    }

    private boolean retain(Checkpoint checkpoint) {
        var previous = pending.captured.get(checkpoint.participant());
        if (previous != null) {
            if (!previous.equals(checkpoint)) { fail(Fault.CONFLICT, checkpoint.participant(), 0); return false; }
            return true;
        }
        pending.bytes += checkpoint.payload().size();
        if (pending.bytes > PlanetTransfer.MAX_BUNDLE_BYTES) { fail(Fault.CAPACITY, "bundle", 0); return false; }
        pending.captured.put(checkpoint.participant(), checkpoint);
        return true;
    }

    private Job validate(PlanetCheckpointBundle.Bundle bundle) {
        // Own the list before enqueueing. No live domain or engine objects cross this boundary.
        return new Job(bundle, validator, writer, nanoTime);
    }
    private boolean complete(Job job) {
        long end = job.future.isDone() ? job.completedAt : nanoTime.getAsLong();
        if (end - job.startedAt >= STORAGE_NANOS) { fail(Fault.TIMEOUT, "bundle", 0); return false; }
        if (!job.future.isDone()) { return false; }
        try {
            var validation = job.future.join();
            if (validation.fault() != Fault.NONE) {
                fail(validation.fault(), validation.participant(), 0); return false;
            }
            return true;
        } catch (CompletionException failed) {
            fail(Fault.UNREADABLE, "bundle", 0); return false;
        }
    }
    private static boolean done(Job job) { return job == null || job.future.isDone(); }

    private Capture result(int examined) {
        if (pending.fault != Fault.NONE) { return refused(pending.fault, pending.failedParticipant, examined); }
        return pending.ready ? new Capture(Progress.READY, List.copyOf(pending.captured.values()), examined,
                Fault.NONE, "") : waiting(examined);
    }
    private Capture fail(Fault fault, String participant, int examined) {
        pending.fault = fault == Fault.NONE ? Fault.UNRESOLVED : fault;
        pending.failedParticipant = participant;
        return refused(pending.fault, participant, examined);
    }
    private static Capture refused(Fault fault, String participant, int examined) {
        return new Capture(Progress.REFUSED, List.of(), examined, fault, participant);
    }
    private static Capture waiting(int examined) {
        return new Capture(Progress.PENDING, List.of(), examined, Fault.NONE, "");
    }
    private void requireOwner() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("checkpoints require game thread"); }
    }

    private static final class Pending {
        final Id id;
        final ShipHandle handle;
        final String binding;
        final List<Checkpoint> retained;
        final Map<String, Checkpoint> captured = new LinkedHashMap<>();
        Job originalValidation;
        Job finalValidation;
        long tick = -1;
        long bytes;
        int examinedThisTick;
        int startedSteps;
        int completedSteps;
        boolean identityStarted;
        boolean ready;
        Fault fault = Fault.NONE;
        String failedParticipant = "";
        Pending(Id id, ShipHandle handle, String binding, List<Checkpoint> retained) {
            this.id = id; this.handle = handle; this.binding = binding; this.retained = List.copyOf(retained);
        }
        Optional<Checkpoint> original(String name) {
            return retained.stream().filter(value -> value.participant().equals(name)).findFirst();
        }
    }

    private static final class Job {
        final long startedAt;
        volatile long completedAt;
        final CompletableFuture<PlanetCheckpointBundle.Validation> future;
        Job(PlanetCheckpointBundle.Bundle bundle, PlanetCheckpointBundle validator, Executor writer,
                LongSupplier clock) {
            startedAt = clock.getAsLong();
            CompletableFuture<PlanetCheckpointBundle.Validation> work = new CompletableFuture<>();
            // Register completion before submission, including executors that run inline or reject the job.
            future = work.handle((value, failure) -> {
                completedAt = clock.getAsLong();
                if (failure != null) { throw new CompletionException(failure); }
                return value;
            });
            try {
                writer.execute(() -> {
                    try { work.complete(validator.validate(bundle)); }
                    catch (RuntimeException | Error failed) { work.completeExceptionally(failed); }
                });
            } catch (RuntimeException refused) { work.completeExceptionally(refused); }
        }
    }
}
