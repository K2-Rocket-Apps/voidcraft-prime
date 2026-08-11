package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.LongConsumer;

/**
 * The Voidcraft-owned ship lifecycle from ADR-0002, Decision D4.
 *
 * <p>ADR-0001 recorded that the audited Valkyrien Skies release publishes no
 * server ship-unload event and that its split and merge events describe a
 * connectivity graph rather than ship identity. This registry therefore derives
 * unload from a bounded loaded-set reconciliation and treats connectivity
 * events only as a hint that starts a reconciliation.</p>
 *
 * <p>Revision 2 addressed four review findings. Reconciliation diffs a dedicated
 * active-id index rather than every record ever seen. A new or reloaded ship
 * stays DISCOVERED until a bounded index build actually publishes, instead of
 * being declared ACTIVE with a hard-coded reason. RECONCILING has an enforced
 * deadline. And every transition out of ACTIVE runs a single lifecycle fence,
 * so accepted commands, staged plans, in-flight jobs, and the physics command
 * slot are invalidated at the moment identity becomes ambiguous rather than one
 * phase later.</p>
 */
public final class LifecycleRegistry {

    public enum State {
        /** No Voidcraft record. */
        UNTRACKED,
        /** Identity minted or rehydrated; derived indexes are not valid yet. */
        DISCOVERED,
        /** Loaded and indexed; commands are accepted. */
        ACTIVE,
        /** Leaving ACTIVE; a final snapshot is held until persistence acknowledges. */
        QUIESCING,
        /** Inferred unload, durably persisted: no jobs, no frames, commands rejected. */
        SUSPENDED,
        /** A structural identity change is being reconciled; commands rejected. */
        RECONCILING,
        /** Persisted record with no matching structure after the grace window. */
        MISSING,
        /** Tombstoned with a reason; retained for a bounded window then pruned. */
        RETIRED
    }

    /** Classification that decides whether an error is retried, degraded, or fatal. */
    public enum ErrorClass {
        TRANSIENT,
        DEGRADED,
        FATAL_FOR_SHIP
    }

    private static final Map<State, Set<State>> LEGAL = new EnumMap<>(State.class);

    static {
        LEGAL.put(State.UNTRACKED, Set.of(State.DISCOVERED));
        LEGAL.put(State.DISCOVERED, Set.of(State.ACTIVE, State.QUIESCING, State.MISSING, State.RETIRED));
        LEGAL.put(State.ACTIVE, Set.of(State.QUIESCING, State.RECONCILING, State.MISSING, State.RETIRED));
        LEGAL.put(State.QUIESCING, Set.of(State.SUSPENDED, State.MISSING, State.RETIRED));
        LEGAL.put(State.SUSPENDED, Set.of(State.DISCOVERED, State.RECONCILING, State.MISSING, State.RETIRED));
        LEGAL.put(State.RECONCILING, Set.of(State.ACTIVE, State.QUIESCING, State.MISSING, State.RETIRED));
        LEGAL.put(State.MISSING, Set.of(State.DISCOVERED, State.RETIRED));
        LEGAL.put(State.RETIRED, Set.of());
    }

    /**
     * Every state except DISCOVERED bumps the epoch on entry. DISCOVERED is the
     * one state that does not, because it is the staging step before an
     * incarnation exists rather than a new incarnation of its own.
     */
    private static final Set<State> EPOCH_BUMPING = Set.of(State.ACTIVE, State.QUIESCING, State.SUSPENDED,
            State.RECONCILING, State.MISSING, State.RETIRED);

    public record Record(long shipId, State state, long epoch, String dimension, String reason, long sinceTick) {
    }

    private final Map<Long, Record> records = new TreeMap<>();
    private final Set<Long> activeIds = new TreeSet<>();
    private final Map<Long, Integer> orphanedComponents = new TreeMap<>();
    private final Map<Long, Long> reconcileDeadline = new TreeMap<>();
    private final Map<Long, Long> retiredAtTick = new TreeMap<>();
    private final List<LongConsumer> fenceHandlers = new ArrayList<>();
    private final Set<Long> retiredForRelease = new TreeSet<>();
    private final int reconcileDeadlineTicks;
    private final int tombstoneRetentionTicks;
    private final int dormantRetentionTicks;
    private long fencesRun;
    private long tombstonesPruned;
    private long shipsRetired;

    public LifecycleRegistry(int reconcileDeadlineTicks, int tombstoneRetentionTicks,
                             int dormantRetentionTicks) {
        if (reconcileDeadlineTicks <= 0 || tombstoneRetentionTicks <= 0 || dormantRetentionTicks <= 0) {
            throw new SpecViolation("lifecycle deadlines and retention must be bounded and positive");
        }
        this.reconcileDeadlineTicks = reconcileDeadlineTicks;
        this.tombstoneRetentionTicks = tombstoneRetentionTicks;
        this.dormantRetentionTicks = dormantRetentionTicks;
    }

    /**
     * Registers one step of the lifecycle fence. Everything that holds work for a
     * ship registers here, so leaving ACTIVE is a single operation rather than a
     * checklist a future contributor can forget half of.
     */
    public void onFence(LongConsumer handler) {
        fenceHandlers.add(handler);
    }

    public State state(long shipId) {
        Record record = records.get(shipId);
        return record == null ? State.UNTRACKED : record.state();
    }

    public long epoch(long shipId) {
        Record record = records.get(shipId);
        return record == null ? 0L : record.epoch();
    }

    public String dimension(long shipId) {
        Record record = records.get(shipId);
        return record == null ? "" : record.dimension();
    }

    public boolean acceptsCommands(long shipId) {
        return state(shipId) == State.ACTIVE;
    }

    public Set<Long> activeIds() {
        return Set.copyOf(activeIds);
    }

    public void transition(TickEngine engine, long shipId, State target, String reason) {
        if (engine.phase() == null || !engine.phase().allowsLifecycleTransition()) {
            throw new SpecViolation("ship lifecycle transition attempted in " + engine.phase()
                    + "; lifecycle moves only in P0_RECONCILE_LIFECYCLE and P8_COMMIT");
        }
        Record current = records.get(shipId);
        State from = current == null ? State.UNTRACKED : current.state();
        if (!LEGAL.getOrDefault(from, Set.of()).contains(target)) {
            throw new SpecViolation("illegal ship lifecycle transition " + from + " -> " + target
                    + " for ship " + shipId);
        }
        long epoch = current == null ? 1L : current.epoch();
        if (EPOCH_BUMPING.contains(target)) {
            epoch++;
        }
        String dimension = current == null ? "overworld" : current.dimension();
        records.put(shipId, new Record(shipId, target, epoch, dimension, reason, engine.tick()));

        if (from == State.ACTIVE && target != State.ACTIVE) {
            activeIds.remove(shipId);
            runFence(engine, shipId, from + "->" + target);
        }
        if (target == State.ACTIVE) {
            activeIds.add(shipId);
        }
        if (target == State.RECONCILING) {
            reconcileDeadline.put(shipId, engine.tick() + reconcileDeadlineTicks);
        } else {
            reconcileDeadline.remove(shipId);
        }
        if (target == State.RETIRED) {
            retiredAtTick.put(shipId, engine.tick());
            retiredForRelease.add(shipId);
            shipsRetired++;
        }
        engine.record("LIFECYCLE", "ship=" + shipId + " " + from + "->" + target
                + " epoch=" + epoch + " reason=" + reason);
    }

    private void runFence(TickEngine engine, long shipId, String cause) {
        fencesRun++;
        engine.record("LIFECYCLE_FENCE", "ship=" + shipId + " cause=" + cause);
        for (LongConsumer handler : fenceHandlers) {
            handler.accept(shipId);
        }
    }

    public long fencesRun() {
        return fencesRun;
    }

    public void changeDimension(TickEngine engine, long shipId, String dimension) {
        if (engine.phase() == null || !engine.phase().allowsLifecycleTransition()) {
            throw new SpecViolation("a ship dimension change attempted in " + engine.phase());
        }
        Record current = records.get(shipId);
        if (current == null || current.state() != State.RECONCILING) {
            throw new SpecViolation("ship " + shipId + " must be RECONCILING before a dimension change; was "
                    + state(shipId));
        }
        records.put(shipId, new Record(shipId, current.state(), current.epoch() + 1, dimension,
                "cross-dimension transfer", engine.tick()));
        engine.record("LIFECYCLE", "ship=" + shipId + " dimension=" + dimension
                + " epoch=" + (current.epoch() + 1));
    }

    /**
     * The bounded loaded-set reconciliation that stands in for the missing VS
     * server unload event. It diffs the loaded snapshot against a dedicated
     * active-id index, so its cost is proportional to loaded plus active ships
     * and not to the number of ships the server has ever seen.
     */
    public void reconcileLoadedSet(TickEngine engine, Set<Long> loadedShipIds,
                                   java.util.function.LongPredicate rehydratable) {
        engine.requirePhase("loaded-set reconciliation", Phase.P0_RECONCILE_LIFECYCLE);
        int visited = 0;
        for (long shipId : loadedShipIds) {
            visited++;
            State current = state(shipId);
            if (current == State.UNTRACKED) {
                transition(engine, shipId, State.DISCOVERED, "appeared in the loaded set");
            } else if (current == State.SUSPENDED) {
                transition(engine, shipId, State.DISCOVERED, "reappeared in the loaded set");
            } else if (current == State.MISSING && rehydratable.test(shipId)) {
                // D4 declares this transition; revision 3 declared it and never
                // took it, so a quarantined ship whose structure reappeared
                // stayed quarantined forever. It is conditional on there being
                // something to rehydrate from, or the recovery would hand a solver
                // a ship with no state.
                transition(engine, shipId, State.DISCOVERED, "structure located in the loaded set");
            }
        }
        for (long shipId : new LinkedHashSet<>(activeIds)) {
            visited++;
            if (!loadedShipIds.contains(shipId)) {
                transition(engine, shipId, State.QUIESCING, "absent from the loaded set");
            }
        }
        engine.record("RECONCILE_LOADED_SET", "loaded=" + loadedShipIds.size()
                + " active=" + activeIds.size() + " visited=" + visited
                + " totalRecords=" + records.size());
    }

    /**
     * Enforces the reconciliation deadline, retires dormant ships, and prunes
     * expired tombstones. A ship that is still in the loaded set is never
     * retired, however long it has been dormant: revision 3 retired one and
     * released its state, and the next reconciliation rediscovered a ship whose
     * aggregates no longer existed, which crashed the tick pipeline.
     */
    public void enforceDeadlines(TickEngine engine, Set<Long> loadedShipIds) {
        engine.requirePhase("enforcing lifecycle deadlines", Phase.P0_RECONCILE_LIFECYCLE);
        for (Map.Entry<Long, Long> entry : new TreeMap<>(reconcileDeadline).entrySet()) {
            if (engine.tick() > entry.getValue()) {
                transition(engine, entry.getKey(), State.MISSING,
                        "reconciliation deadline expired after " + reconcileDeadlineTicks + " ticks");
            }
        }
        // A ship that has been dormant for longer than the rehydration window is
        // retired, which is what makes tombstone pruning and state release
        // reachable at all rather than dead code.
        for (Map.Entry<Long, Record> entry : new TreeMap<>(records).entrySet()) {
            Record record = entry.getValue();
            boolean dormant = record.state() == State.SUSPENDED || record.state() == State.MISSING;
            if (dormant && loadedShipIds.contains(entry.getKey())) {
                engine.record("RETIREMENT_HELD", "ship=" + entry.getKey() + " state=" + record.state()
                        + " reason=still-in-loaded-set");
                continue;
            }
            if (dormant && engine.tick() > record.sinceTick() + dormantRetentionTicks) {
                transition(engine, entry.getKey(), State.RETIRED,
                        "dormant for " + dormantRetentionTicks + " ticks");
            }
        }
        for (Map.Entry<Long, Long> entry : new TreeMap<>(retiredAtTick).entrySet()) {
            if (engine.tick() > entry.getValue() + tombstoneRetentionTicks) {
                records.remove(entry.getKey());
                retiredAtTick.remove(entry.getKey());
                orphanedComponents.remove(entry.getKey());
                tombstonesPruned++;
                engine.record("TOMBSTONE_PRUNED", "ship=" + entry.getKey());
            }
        }
    }

    /** Ships retired since the last call, whose domain state may now be released. */
    public Set<Long> takeRetiredForRelease() {
        Set<Long> taken = Set.copyOf(retiredForRelease);
        retiredForRelease.clear();
        return taken;
    }

    public long tombstonesPruned() {
        return tombstonesPruned;
    }

    public long shipsRetired() {
        return shipsRetired;
    }

    /**
     * Completes the index build that DISCOVERED is waiting on. A ship only
     * becomes ACTIVE when a real index publication says its derived state is
     * usable.
     */
    public void indexBuildPublished(TickEngine engine, long shipId) {
        engine.requirePhase("publishing an index build", Phase.P8_COMMIT);
        if (state(shipId) != State.DISCOVERED) {
            throw new SpecViolation("index build published for ship " + shipId + " in state " + state(shipId));
        }
        transition(engine, shipId, State.ACTIVE, "index build published");
    }

    /** Acknowledges durable persistence, releasing a quiescing ship's ownership. */
    public void persistenceAcknowledged(TickEngine engine, long shipId) {
        engine.requirePhase("acknowledging persistence", Phase.P8_COMMIT);
        if (state(shipId) != State.QUIESCING) {
            throw new SpecViolation("persistence acknowledged for ship " + shipId
                    + " which is " + state(shipId) + ", not QUIESCING");
        }
        transition(engine, shipId, State.SUSPENDED, "persistence acknowledged");
    }

    public void persistenceFailed(TickEngine engine, long shipId, String detail) {
        engine.requirePhase("recording a persistence failure", Phase.P8_COMMIT);
        transition(engine, shipId, State.MISSING, "persistence failed: " + detail);
    }

    /**
     * Components whose blocks are not found in any successor after a split or
     * merge are retained as orphaned, never silently deleted.
     */
    public void markOrphaned(TickEngine engine, long shipId, int componentCount) {
        engine.requirePhase("orphaning components", Phase.P8_COMMIT);
        orphanedComponents.merge(shipId, componentCount, Integer::sum);
        engine.record("COMPONENTS_ORPHANED", "ship=" + shipId + " count=" + componentCount);
    }

    public int orphanedComponents(long shipId) {
        return orphanedComponents.getOrDefault(shipId, 0);
    }

    public ErrorClass classify(String errorKind) {
        return switch (errorKind) {
            case "job-queue-full", "physics-frame-late", "replication-queue-full" -> ErrorClass.TRANSIENT;
            case "topology-rebuild-failed", "metrics-sink-unavailable", "index-build-failed" -> ErrorClass.DEGRADED;
            case "persistence-schema-mismatch", "identity-collision", "persistence-write-failed"
                    -> ErrorClass.FATAL_FOR_SHIP;
            default -> throw new SpecViolation("unclassified lifecycle error kind " + errorKind
                    + "; ADR-0002 requires every error to declare a class");
        };
    }

    public int recordCount() {
        return records.size();
    }

    public Map<Long, Record> records() {
        return Map.copyOf(records);
    }
}
