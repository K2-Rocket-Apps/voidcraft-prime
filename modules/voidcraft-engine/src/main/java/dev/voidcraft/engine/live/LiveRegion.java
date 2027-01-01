package dev.voidcraft.engine.live;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
    private final Map<DamageBatch.Address, EngineRegion.LostCell> removed = new HashMap<>();
    private Submission pending;
    private long seal = -1;
    private DamageWrites writes;
    private Delivery delivery;
    private Runnable committed = () -> { };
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
        this.writes = new DamageWrites(region.config().worldBlocksPerTick());
        this.published = EngineClock.begin(region.view(), saved);
    }

    /** A completed tick whose last writes have not reached the world yet. */
    public record Delivery(TickResult tick, EngineClock clock, EngineClock before) {
    }

    /** Raw solver memory and the still visible side of a partially completed step belong to one save. */
    public record Snapshot(EngineRegion.Snapshot solver, EngineClock clock, StepResult deferred,
            Map<BodyId, ShipTime> recalled, long seal, DamageWrites.Snapshot writes, Optional<Delivery> delivery,
            Map<DamageBatch.Address, EngineRegion.LostCell> removed) {
        public Snapshot {
            recalled = Map.copyOf(recalled);
            removed = Map.copyOf(removed);
            var next = delivery.map(Delivery::clock).orElse(clock);
            if (solver.step() != deferred.step() || next.view().step() != solver.step()
                    || delivery.isEmpty() != writes.waiting().isEmpty() || writes.newest() > seal
                    || writes.limit() != solver.config().worldBlocksPerTick()) {
                throw new IllegalArgumentException("inconsistent region save");
            }
        }

        public LiveRegion restore(MaterialTable table, GroundSource ground, List<OutsideForce> outside,
                Executor executor) {
            EngineRegion region = solver.restore(table, ground, outside);
            LiveRegion live = new LiveRegion(region, executor);
            live.published = clock;
            live.seal = seal;
            live.writes = writes.restore();
            live.delivery = delivery.orElse(null);
            live.completed.restore(delivery.map(Delivery::clock).orElse(clock).view(), deferred);
            live.restored.putAll(recalled);
            live.removed.putAll(removed);
            return live;
        }
    }

    /** Call after opening the last tick, including when it still has writes to finish. */
    public Snapshot snapshot() {
        checkOwner();
        if (pending != null) {
            throw new IllegalStateException("open the sealed tick before saving");
        }
        return new Snapshot(region.snapshot(), published, completed.snapshot(region.view()), restored,
                seal, writes.snapshot(), Optional.ofNullable(delivery), removed);
    }

    /** Seals immutable input. A skipped tick contributes forces but consumes no simulation time. */
    public void seal(StepInput input, boolean advance) {
        seal(input, advance, () -> { });
    }

    /** Use the same increasing number as the immutable block snapshot supplied by the server. */
    public void seal(long number, StepInput input, boolean advance) {
        seal(number, input, advance, () -> { });
    }

    /** Seed a ship recalled between ticks with her saved ship time before the next submission. */
    public void restoreTime(BodyId id, ShipTime clock) {
        checkOwner();
        if (pending != null || delivery != null || published.times().containsKey(id)) {
            throw new IllegalStateException("restore a new ship only between solves");
        }
        var body = region.view().bodies().get(id);
        if (body == null || clock.finished() != body.finishedSteps()) {
            throw new IllegalArgumentException("saved time does not match recalled body");
        }
        restored.put(id, clock);
    }

    long nextSeal() {
        checkOwner();
        return Math.incrementExact(seal);
    }

    /** A retired, still-visible body cannot consume a push. Unknown bodies are still rejected by the solver. */
    private StepInput activeForces(StepInput input) {
        if (input.forces().isEmpty()) {
            return input;
        }
        var active = region.view().bodies();
        var visible = published.view().bodies();
        var unfinished = completed.unfinished();
        var kept = input.forces().stream().filter(frame -> active.containsKey(frame.body())
                || !visible.containsKey(frame.body()) || delivery == null && !unfinished.contains(frame.body()))
                .toList();
        return kept.size() == input.forces().size() ? input : new StepInput(kept, input.rules(), input.faces(),
                input.nobodyNear(), input.keepAwake(), input.joints(), input.links());
    }

    void seal(StepInput input, boolean advance, Runnable committed) {
        seal(nextSeal(), input, advance, committed);
    }

    void seal(long number, StepInput input, boolean advance, Runnable committed) {
        checkOwner();
        if (pending != null || advance && delivery != null) {
            throw new IllegalStateException("collect the previous tick before sealing another");
        }
        Objects.requireNonNull(input, "input");
        if (number <= seal) {
            throw new IllegalArgumentException("seals must advance");
        }
        StepInput active = activeForces(input);
        if (!advance) {
            region.deferForces(active.forces());
            seal = number;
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
        StepInput reserved = completed.reserve(active);
        FutureTask<TickResult> job = new FutureTask<>(() -> region.tick(reserved, cell ->
                removed.put(new DamageBatch.Address(cell.owner().id(), cell.cell()), cell)));
        executor.execute(job);
        pending = new Submission(job, before, committed);
        seal = number;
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

    /** A partially written tick is saved with its uncommitted poses. Drain it before starting another solve. */
    public boolean writing() {
        checkOwner();
        return delivery != null;
    }

    /**
     * The server calls this once per tick. Reconcile denied and stale edits before publication.
     * When an allowance runs out, the remaining edits stay with this delivery, even through a save.
     */
    public Optional<TickResult> openWorld(DamageWrites.Blocks blocks, Consumer<DamageWrites.Result> reconcile) {
        checkOwner();
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(reconcile, "reconcile");
        if (delivery == null) {
            if (pending == null) {
                return Optional.empty();
            }
            collect();
            writes.enqueue(seal, delivery.tick());
            // From here the inputs are durably represented in the pending delivery. The callback
            // only acknowledges one-shot requests and cannot be serialized through a restart.
            committed.run();
            committed = () -> { };
        }
        applying = true;
        var before = region.view();
        var result = writes.apply(blocks);
        refused(result);
        reconcile.accept(result);
        refresh(before);
        if (result.waiting() != 0) {
            applying = false;
            return Optional.empty();
        }
        region.written(completed.unfinished());
        return publish();
    }

    /** Address refusals against the actual region, including a solver reconstructed during this delivery. */
    private void refused(DamageWrites.Result result) {
        if (result.refused().isEmpty() && result.stale().isEmpty()) {
            return;
        }
        var discarded = new HashSet<Change>();
        var retained = new HashSet<BodyId>();
        var skipped = new HashSet<DamageBatch.Address>();
        for (var edit : result.refused()) {
            var change = edit.change();
            if (change instanceof Change.CellLost || change instanceof Change.Debris) {
                // edit.body() addresses the world at the seal. The solver already handed these cells to the child.
                BodyId owner = change.body();
                var key = new DamageBatch.Address(owner, edit.cell());
                var loss = removed.get(key);
                boolean consumed = !region.view().bodies().containsKey(owner);
                if (loss != null) {
                    var previous = delivery.before().view().bodies().getOrDefault(owner, loss.owner());
                    region.restoreCell(loss, previous);
                } else if (!consumed && change instanceof Change.CellLost block) {
                    region.giveBack(owner, edit.cell(), block.block());
                } else {
                    throw new IllegalStateException("missing pre-loss state for " + key);
                }
                if (consumed) {
                    retained.add(owner);
                }
            }
        }
        for (var edits : List.of(result.refused(), result.stale())) {
            for (var edit : edits) {
                if (edit.ground()) {
                    region.groundChanged(List.of(edit.cell()));
                }
                if (edit.change() instanceof Change.Debris debris) {
                    skipped.add(new DamageBatch.Address(debris.body(), edit.cell()));
                } else {
                    discarded.add(edit.change());
                }
            }
        }
        var steps = new ArrayList<StepResult>();
        for (var step : delivery.tick().steps()) {
            List<Change> accepted = new ArrayList<>();
            var origins = new HashMap<Integer, StepResult.Origin>();
            for (int i = 0; i < step.changes().size(); i++) {
                var change = step.changes().get(i);
                if (discarded.contains(change)
                        || change instanceof Change.Removed && retained.contains(change.body())) {
                    continue;
                }
                if (change instanceof Change.Debris debris && !skipped.isEmpty()) {
                    var kept = debris.cells().cells().stream().filter(cell ->
                            !skipped.contains(new DamageBatch.Address(debris.body(), cell))).toList();
                    if (kept.isEmpty()) {
                        continue;
                    }
                    if (kept.size() != debris.cells().count()) {
                        change = new Change.Debris(debris.step(), debris.body(), debris.brokenBy(),
                                CellMask.of(kept), debris.velocity(), debris.spin());
                    }
                }
                if (step.origins().containsKey(i)) {
                    origins.put(accepted.size(), step.origins().get(i));
                }
                accepted.add(change);
            }
            steps.add(new StepResult(step.view(), accepted, step.groups(), step.faces(), step.unfinished(), origins));
        }
        delivery = new Delivery(new TickResult(steps, delivery.tick().work()), delivery.clock(), delivery.before());
    }

    /** Synchronous consumers with no write backlog. World adapters must use openWorld. */
    Optional<TickResult> open(Consumer<TickResult> apply) {
        checkOwner();
        Objects.requireNonNull(apply, "apply");
        if (delivery != null) {
            throw new IllegalStateException("finish writing this tick before opening another");
        }
        if (pending == null) {
            return Optional.empty();
        }
        collect();
        var before = region.view();
        apply.accept(delivery.tick());
        refresh(before);
        return publish();
    }

    private void refresh(RegionView before) {
        if (before != region.view()) {
            var last = delivery.clock().view();
            var revised = completed.visible(region.view());
            var times = new HashMap<>(delivery.clock().times());
            for (var id : revised.bodies().keySet()) {
                if (!times.containsKey(id)) {
                    times.put(id, delivery.before().next(revised, delivery.tick()).time(id));
                }
            }
            var clock = new EngineClock(completed.reconcile(last, revised), times);
            var steps = new ArrayList<>(delivery.tick().steps());
            if (!steps.isEmpty()) {
                var end = steps.get(steps.size() - 1);
                steps.set(steps.size() - 1, new StepResult(clock.view(), end.changes(), end.groups(), end.faces(),
                        end.unfinished(), end.origins()));
            }
            delivery = new Delivery(new TickResult(steps, delivery.tick().work()), clock, delivery.before());
        }
    }

    private Optional<TickResult> publish() {
        committed.run();
        committed = () -> { };
        restored.clear();
        var unfinished = completed.unfinished();
        removed.keySet().removeIf(address -> !unfinished.contains(address.body()));
        published = delivery.clock();
        var result = delivery.tick();
        delivery = null;
        applying = false;
        return Optional.of(result);
    }

    private void collect() {
        Submission submitted = pending;
        // FutureTask allows only one runner, even if the worker starts in this call.
        FutureTask<TickResult> job = submitted.task();
        job.run();
        try {
            TickResult raw = job.get();
            pending = null;
            applying = true;
            // A failed application leaves the region closed. Continuing would publish
            // the next step on top of partially written blocks.
            TickResult result = completed.collect(submitted.before().view(), raw, seal);
            RegionView last = result == raw || result.steps().isEmpty() ? completed.visible(region.view())
                    : result.steps().get(result.steps().size() - 1).view();
            EngineClock next = submitted.before().next(last, result);
            delivery = new Delivery(result, next, submitted.before());
            committed = submitted.committed();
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
