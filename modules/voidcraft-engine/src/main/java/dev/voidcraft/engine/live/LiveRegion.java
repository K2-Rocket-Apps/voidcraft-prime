package dev.voidcraft.engine.live;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.material.MaterialTable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.function.Consumer;

/**
 * One region between server ticks. Only the owning thread can seal or collect a tick.
 * Between those calls only the job may change the region. Its ground source and
 * outside forces must already be snapshots, with no calls back into the game.
 */
public final class LiveRegion {

    private final Thread owner = Thread.currentThread();
    private final EngineRegion region;
    private final Executor executor;
    private final CompletedSteps completed;
    private record Submission(FutureTask<TickResult> task, EngineClock before, Runnable committed) {
    }

    private final Map<BodyId, ShipTime> restored = new HashMap<>();
    private Submission pending;
    private volatile EngineClock published;
    private boolean applying;

    /** The server owns the executor, which can serve several independent regions. */
    public LiveRegion(EngineRegion region, Executor executor) {
        this(region, executor, Map.of());
    }

    /** Restored ships keep the fraction of a tick they had already earned when the region was saved. */
    public LiveRegion(EngineRegion region, Executor executor, Map<BodyId, ShipTime> saved) {
        this.region = Objects.requireNonNull(region, "region");
        if (region.config().stepsPerTick() != RegionConfig.STANDARD.stepsPerTick()) {
            throw new IllegalArgumentException("the live clock requires three steps per server tick");
        }
        this.executor = Objects.requireNonNull(executor, "executor");
        this.completed = new CompletedSteps(region.config().patchesPerGroup());
        this.published = EngineClock.begin(region.view(), saved);
    }

    /** Raw solver memory and the still visible side of a partially completed step belong to one save. */
    public record Snapshot(EngineRegion.Snapshot solver, EngineClock clock, StepResult deferred,
            Map<BodyId, ShipTime> recalled) {
        public Snapshot {
            recalled = Map.copyOf(recalled);
            if (solver.step() != deferred.step() || clock.view().step() != solver.step()) {
                throw new IllegalArgumentException("inconsistent region save");
            }
        }

        public LiveRegion restore(MaterialTable table, GroundSource ground, List<OutsideForce> outside,
                Executor executor) {
            EngineRegion region = solver.restore(table, ground, outside);
            LiveRegion live = new LiveRegion(region, executor);
            live.published = clock;
            live.completed.restore(clock.view(), deferred);
            live.restored.putAll(recalled);
            return live;
        }
    }

    /** Call after opening the last tick, on the server thread. */
    public Snapshot snapshot() {
        checkOwner();
        if (pending != null) {
            throw new IllegalStateException("open the sealed tick before saving");
        }
        return new Snapshot(region.snapshot(), published, completed.snapshot(region.view()), restored);
    }

    /** Seals immutable input. A skipped tick contributes forces but consumes no simulation time. */
    public void seal(StepInput input, boolean advance) {
        seal(input, advance, () -> { });
    }

    /** Seed a ship recalled between ticks with her saved ship time before the next submission. */
    public void restoreTime(BodyId id, ShipTime clock) {
        checkOwner();
        if (pending != null || published.times().containsKey(id)) {
            throw new IllegalStateException("restore a new ship only between solves");
        }
        var body = region.view().bodies().get(id);
        if (body == null || clock.finished() != body.finishedSteps()) {
            throw new IllegalArgumentException("saved time does not match recalled body");
        }
        restored.put(id, clock);
    }

    void seal(StepInput input, boolean advance, Runnable committed) {
        checkOwner();
        if (pending != null) {
            throw new IllegalStateException("collect the previous tick before sealing another");
        }
        Objects.requireNonNull(input, "input");
        if (!advance) {
            region.deferForces(input.forces());
            return;
        }
        RegionView current = completed.visible(region.view());
        EngineClock before = published;
        if (current != published.view() || !restored.isEmpty()) {
            Map<BodyId, ShipTime> clocks = new HashMap<>(published.times());
            clocks.putAll(restored);
            clocks.keySet().retainAll(current.bodies().keySet());
            before = EngineClock.begin(current, clocks);
        }
        StepInput reserved = completed.reserve(input);
        FutureTask<TickResult> job = new FutureTask<>(() -> region.tick(reserved));
        executor.execute(job);
        pending = new Submission(job, before, committed);
    }

    /** The last fully applied view. A worker may already have advanced its private copy. */
    public RegionView view() {
        return published.view();
    }

    /** Take one snapshot for consumers that require both body poses and ship time. */
    public EngineClock clock() {
        return published;
    }

    /** Collects a tick when the caller owns no external blocks to update. */
    public Optional<TickResult> open() {
        return open(ignored -> { });
    }

    /** Collects the previous tick once. Apply all writes on the owner thread before publishing any poses. */
    public Optional<TickResult> open(Consumer<TickResult> apply) {
        checkOwner();
        Objects.requireNonNull(apply, "apply");
        Submission submitted = pending;
        if (submitted == null) {
            return Optional.empty();
        }
        // FutureTask allows only one runner, even if the worker starts in this call.
        FutureTask<TickResult> job = submitted.task();
        job.run();
        try {
            TickResult raw = job.get();
            pending = null;
            applying = true;
            // A failed application leaves the region closed. Continuing would publish
            // the next step on top of partially written blocks.
            TickResult result = completed.collect(submitted.before().view(), raw);
            RegionView last = result == raw || result.steps().isEmpty() ? completed.visible(region.view())
                    : result.steps().get(result.steps().size() - 1).view();
            EngineClock next = submitted.before().next(last, result);
            apply.accept(result);
            submitted.committed().run();
            restored.clear();
            published = next;
            applying = false;
            return Optional.of(result);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted joining the ship solver", interrupted);
        } catch (ExecutionException failure) {
            pending = null;
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException exception) {
                throw exception;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("ship solver failed", cause);
        }
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("only the region owner can seal or publish a tick");
        }
        if (applying) {
            throw new IllegalStateException("the last tick has not finished writing its blocks");
        }
    }
}
