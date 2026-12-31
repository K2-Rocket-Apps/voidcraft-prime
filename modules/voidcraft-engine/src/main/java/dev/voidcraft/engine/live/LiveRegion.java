package dev.voidcraft.engine.live;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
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
    private FutureTask<TickResult> pending;
    private volatile EngineClock published;
    private boolean applying;

    /** The server owns the executor, which can serve several independent regions. */
    public LiveRegion(EngineRegion region, Executor executor) {
        this(region, executor, Map.of());
    }

    /** Restored ships keep the fraction of a tick they had already earned when the region was saved. */
    public LiveRegion(EngineRegion region, Executor executor, Map<BodyId, ShipTime> saved) {
        this.region = Objects.requireNonNull(region, "region");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.published = EngineClock.begin(region.view(), saved);
    }

    /** Seals immutable input. A skipped tick contributes forces but consumes no simulation time. */
    public void seal(StepInput input, boolean advance) {
        checkOwner();
        if (pending != null) {
            throw new IllegalStateException("collect the previous tick before sealing another");
        }
        Objects.requireNonNull(input, "input");
        if (!advance) {
            region.deferForces(input.forces());
            return;
        }
        FutureTask<TickResult> job = new FutureTask<>(() -> region.tick(input));
        executor.execute(job);
        pending = job;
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
        FutureTask<TickResult> job = pending;
        if (job == null) {
            return Optional.empty();
        }
        // FutureTask allows only one runner, even if the worker starts in this call.
        job.run();
        try {
            TickResult result = job.get();
            pending = null;
            applying = true;
            // A failed application leaves the region closed. Continuing would publish
            // the next step on top of partially written blocks.
            EngineClock next = published.next(region.view(), result);
            apply.accept(result);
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
