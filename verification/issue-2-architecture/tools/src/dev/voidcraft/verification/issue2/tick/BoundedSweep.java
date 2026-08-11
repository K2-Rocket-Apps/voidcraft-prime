package dev.voidcraft.verification.issue2.tick;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Proves the "no unbounded work list" rule instead of asserting it.
 *
 * <p>Revision 2 introduced this sweep as an allowlist of prose: a collection
 * field passed if someone had written a sentence about it. A review then found
 * that one of those sentences was false and two described dead code, and
 * reproduced an unbounded list behind a "bounded by the queue" justification.
 * Revision 3 therefore requires every justification to carry a
 * <em>machine-checkable maximum</em>, and evaluates it against the live object
 * graph after each scenario. A field with no evaluable bound fails the sweep
 * rather than passing it with a comment.</p>
 */
public final class BoundedSweep {

    /** A collection field that is not a queue, with the maximum it must never exceed. */
    private record Bound(int maximum, String reason) {
    }

    private static final List<Class<?>> SWEPT = List.of(
            Sim.class,
            AuthoritativeState.class,
            LifecycleRegistry.class,
            CausalJournal.class,
            CommandPipeline.class,
            ReplicationBuilder.class,
            TopologyJobs.class,
            PhysicsBridge.class);

    private static final Map<String, Bound> BOUNDS = new LinkedHashMap<>();

    static {
        // Registries and indexes bounded by the number of ships, observers,
        // sessions, or enum constants in the fixtures the scenarios build.
        BOUNDS.put("Sim.loadedShips", new Bound(64, "one entry per loaded ship"));
        BOUNDS.put("Sim.actuatorGenerations", new Bound(64, "one entry per declared ship"));
        BOUNDS.put("Sim.resourceAvailability", new Bound(32, "one entry per declared resource key"));
        BOUNDS.put("Sim.ackedThisTick", new Bound(256, "cleared every tick; bounded by the ack queue"));
        BOUNDS.put("Sim.commandVersionsThisTick", new Bound(16, "cleared every tick; one per validated command"));
        BOUNDS.put("Sim.indexBuilds", new Bound(64, "one entry per DISCOVERED ship"));
        BOUNDS.put("Sim.lastSolvedTick", new Bound(64, "one entry per active ship"));
        BOUNDS.put("Sim.awaitingPersistenceAck", new Bound(64, "one entry per QUIESCING ship"));
        BOUNDS.put("Sim.releaseAfterAck", new Bound(64, "drained every P10"));
        BOUNDS.put("Sim.commandedShipsThisTick", new Bound(64, "cleared every tick"));
        BOUNDS.put("Sim.resolvedThisTick", new Bound(64, "cleared every tick; bounded by the mutation budget"));
        BOUNDS.put("Sim.lastTopology", new Bound(64, "replaced every tick"));
        BOUNDS.put("Sim.lastPayloads", new Bound(64, "replaced every tick; two payloads per observer"));
        BOUNDS.put("Sim.lastCommittedPlans", new Bound(64, "replaced every tick"));
        BOUNDS.put("AuthoritativeState.aggregates", new Bound(256, "two per declared ship; released on retire"));
        BOUNDS.put("AuthoritativeState.regionVersions", new Bound(256, "one per declared region"));
        BOUNDS.put("AuthoritativeState.dirtyRegions", new Bound(256, "subset of regionVersions"));
        BOUNDS.put("AuthoritativeState.dirtyAggregatesThisTick", new Bound(256, "cleared every P10"));
        BOUNDS.put("AuthoritativeState.shipsDirtyThisTick", new Bound(64, "cleared every P10"));
        BOUNDS.put("AuthoritativeState.planRejections", new Bound(8, "one counter per PlanReject constant"));
        BOUNDS.put("LifecycleRegistry.records", new Bound(128, "pruned on the tombstone window"));
        BOUNDS.put("LifecycleRegistry.activeIds", new Bound(64, "subset of records in state ACTIVE"));
        BOUNDS.put("LifecycleRegistry.orphanedComponents", new Bound(64, "pruned with the tombstone"));
        BOUNDS.put("LifecycleRegistry.reconcileDeadline", new Bound(64, "one per RECONCILING ship"));
        BOUNDS.put("LifecycleRegistry.retiredAtTick", new Bound(128, "pruned on expiry"));
        BOUNDS.put("LifecycleRegistry.retiredForRelease", new Bound(64, "drained every P10"));
        BOUNDS.put("LifecycleRegistry.fenceHandlers", new Bound(8, "fixed at wiring time"));
        BOUNDS.put("CausalJournal.detail", new Bound(128, "one ring per tracked ship, globally capped"));
        BOUNDS.put("CausalJournal.aggregates", new Bound(128, "one table per tracked ship, globally capped"));
        BOUNDS.put("CausalJournal.nextSequence", new Bound(128, "removed on release"));
        BOUNDS.put("CausalJournal.clientFacingDroppedThisTick",
                new Bound(128, "one entry per tracked ship; cleared when the tick rolls"));
        BOUNDS.put("CommandPipeline.sessions", new Bound(64, "one per open session"));
        BOUNDS.put("CommandPipeline.lastSequenceBySession", new Bound(64, "one per session"));
        BOUNDS.put("CommandPipeline.highestReceivedSequence",
                new Bound(64, "one per open session; authenticated before allocation, cleared on close"));
        BOUNDS.put("CommandPipeline.submissionsThisWindow", new Bound(64, "cleared every validation phase"));
        BOUNDS.put("CommandPipeline.unreportedSupersessions", new Bound(64, "one counter per session"));
        BOUNDS.put("CommandPipeline.permissions", new Bound(64, "one per actor"));
        BOUNDS.put("CommandPipeline.stationLeases", new Bound(64, "one per ship and station"));
        BOUNDS.put("CommandPipeline.admissionRound",
                new Bound(64, "one per session still owed a turn in the open admission round"));
        BOUNDS.put("CommandPipeline.sensorEntitlements", new Bound(64, "one per actor"));
        BOUNDS.put("CommandPipeline.rejectionCounts", new Bound(32, "one counter per Rejection constant"));
        BOUNDS.put("CommandPipeline.handlers", new Bound(32, "one per CommandKind constant"));
        BOUNDS.put("ReplicationBuilder.observers", new Bound(64, "one per subscribed observer"));
        BOUNDS.put("ReplicationBuilder.outbound", new Bound(64, "one queue set per observer"));
        BOUNDS.put("ReplicationBuilder.resyncBuffer", new Bound(64, "one bounded queue per resyncing observer"));
        BOUNDS.put("ReplicationBuilder.snapshotInProgress", new Bound(64, "subset of observers"));
        BOUNDS.put("ReplicationBuilder.resyncRequired", new Bound(64, "subset of observers"));
        BOUNDS.put("TopologyJobs.running", new Bound(8, "bounded by maxConcurrent"));
        BOUNDS.put("TopologyJobs.regionsInFlight", new Bound(64, "bounded by pending plus running"));
        BOUNDS.put("TopologyJobs.rejectionCounts", new Bound(16, "one counter per RejectReason constant"));
        BOUNDS.put("PhysicsBridge.commandSlots", new Bound(64, "one slot per ship"));
        BOUNDS.put("PhysicsBridge.resultRings", new Bound(64, "one bounded ring per ship"));
        BOUNDS.put("PhysicsBridge.lastAcceptedPhysTick", new Bound(64, "exactly one watermark per ship"));
        BOUNDS.put("PhysicsBridge.lastPublishedFrameVersion", new Bound(64, "one per ship"));
        BOUNDS.put("PhysicsBridge.outOfOrderStreaks", new Bound(64, "one per ship, cleared on accept or fence"));
        BOUNDS.put("PhysicsBridge.rejectionCounts", new Bound(16, "one counter per Rejection constant"));
    }

    /** Totals across the values of a map of collections, where the real bound lives. */
    private static final Map<String, Bound> NESTED_BOUNDS = new LinkedHashMap<>();

    static {
        NESTED_BOUNDS.put("CausalJournal.detail",
                new Bound(256, "total retained detail entries across all ships"));
        NESTED_BOUNDS.put("CausalJournal.aggregates",
                new Bound(256, "total aggregate rows across all ships"));
        NESTED_BOUNDS.put("ReplicationBuilder.outbound",
                new Bound(512, "total per-class queues across all observers"));
        NESTED_BOUNDS.put("CommandPipeline.permissions",
                new Bound(512, "total granted permissions across all actors"));
        NESTED_BOUNDS.put("CommandPipeline.sensorEntitlements",
                new Bound(512, "total contacts across all actors"));
    }

    private BoundedSweep() {
    }

    /**
     * Where the model itself enforces a runtime capacity, the sweep measures
     * against that capacity rather than the static envelope, so a fixture
     * constant looser than the configured cap can never hide a violated cap.
     * The static maxima remain for structures whose scale is fixture-defined;
     * their real numeric budgets are Issue #3's decision, not this sweep's.
     */
    private static Integer derivedMaximum(Sim sim, String key) {
        return switch (key) {
            case "TopologyJobs.running" -> sim.jobs.maxConcurrentWorkers();
            case "Sim.lastPayloads" -> 2 * sim.replication.maxObservers();
            case "ReplicationBuilder.observers",
                    "ReplicationBuilder.outbound",
                    "ReplicationBuilder.resyncBuffer",
                    "ReplicationBuilder.snapshotInProgress",
                    "ReplicationBuilder.resyncRequired" -> sim.replication.maxObservers();
            default -> null;
        };
    }

    private static Integer derivedNestedMaximum(Sim sim, String key) {
        return switch (key) {
            case "CausalJournal.detail" -> sim.journal.globalDetailCapacity();
            case "CausalJournal.aggregates" -> sim.journal.globalAggregateCapacity();
            case "ReplicationBuilder.outbound" ->
                    sim.replication.maxObservers() * ReplicationBuilder.StreamClass.values().length;
            default -> null;
        };
    }

    /** The maximum the sweep evaluates for a field on this simulation. */
    public static int evaluatedMaximum(Sim sim, String key) {
        Integer derived = derivedMaximum(sim, key);
        if (derived != null) {
            return derived;
        }
        Bound bound = BOUNDS.get(key);
        return bound == null ? -1 : bound.maximum();
    }

    /** The maximum the sweep evaluates for a field's nested total on this simulation. */
    public static int evaluatedNestedMaximum(Sim sim, String key) {
        Integer derived = derivedNestedMaximum(sim, key);
        if (derived != null) {
            return derived;
        }
        Bound bound = NESTED_BOUNDS.get(key);
        return bound == null ? -1 : bound.maximum();
    }

    private static int nestedTotal(Object target, Field field) {
        try {
            field.setAccessible(true);
            Object value = field.get(target);
            if (!(value instanceof Map<?, ?> map)) {
                return 0;
            }
            int total = 0;
            for (Object element : map.values()) {
                if (element instanceof Collection<?> collection) {
                    total += collection.size();
                } else if (element instanceof Map<?, ?> nested) {
                    total += nested.size();
                }
            }
            return total;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            throw new SpecViolation("could not evaluate the nested bound on " + field.getName()
                    + ": " + failure);
        }
    }

    public record Finding(String field, String detail) {
    }

    /** Collection fields with neither a bounded queue nor a declared maximum. */
    public static List<Finding> undeclaredFields() {
        List<Finding> findings = new ArrayList<>();
        for (Class<?> type : SWEPT) {
            for (Field field : collectionFields(type)) {
                String key = type.getSimpleName() + "." + field.getName();
                if (!BOUNDS.containsKey(key)) {
                    findings.add(new Finding(key, "no declared maximum"));
                }
            }
        }
        return List.copyOf(findings);
    }

    /**
     * Evaluates every declared maximum against a live simulation. This is the
     * part revision 2 was missing: a justification that is never checked is a
     * comment, not a bound.
     */
    public static List<Finding> exceededBounds(Sim sim) {
        List<Finding> findings = new ArrayList<>();
        Map<Class<?>, Object> targets = new LinkedHashMap<>();
        targets.put(Sim.class, sim);
        targets.put(AuthoritativeState.class, sim.state);
        targets.put(LifecycleRegistry.class, sim.lifecycle);
        targets.put(CausalJournal.class, sim.journal);
        targets.put(CommandPipeline.class, sim.commands);
        targets.put(ReplicationBuilder.class, sim.replication);
        targets.put(TopologyJobs.class, sim.jobs);
        targets.put(PhysicsBridge.class, sim.physics);

        for (Map.Entry<Class<?>, Object> target : targets.entrySet()) {
            for (Field field : collectionFields(target.getKey())) {
                String key = target.getKey().getSimpleName() + "." + field.getName();
                Bound bound = BOUNDS.get(key);
                if (bound == null) {
                    continue;
                }
                int maximum = evaluatedMaximum(sim, key);
                int size = sizeOf(target.getValue(), field);
                if (size > maximum) {
                    findings.add(new Finding(key, size + " exceeds evaluated maximum " + maximum
                            + " (" + bound.reason() + ")"));
                }
                // Revision 3's sweep measured only the outer collection, so a
                // map of maps could hold ten times its declared total while the
                // sweep reported nothing. Nested totals are measured too.
                int nested = nestedTotal(target.getValue(), field);
                int nestedMaximum = evaluatedNestedMaximum(sim, key);
                if (nestedMaximum >= 0 && nested > nestedMaximum) {
                    Bound nestedBound = NESTED_BOUNDS.get(key);
                    findings.add(new Finding(key + "[nested]", nested + " exceeds evaluated maximum "
                            + nestedMaximum
                            + (nestedBound == null ? "" : " (" + nestedBound.reason() + ")")));
                }
            }
        }
        return List.copyOf(findings);
    }

    private static List<Field> collectionFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType() == BoundedQueue.class) {
                continue;
            }
            if (Collection.class.isAssignableFrom(field.getType())
                    || Map.class.isAssignableFrom(field.getType())) {
                fields.add(field);
            }
        }
        return fields;
    }

    private static int sizeOf(Object target, Field field) {
        try {
            field.setAccessible(true);
            Object value = field.get(target);
            if (value instanceof Collection<?> collection) {
                return collection.size();
            }
            if (value instanceof Map<?, ?> map) {
                return map.size();
            }
            return 0;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            throw new SpecViolation("could not evaluate the declared bound on " + field.getName()
                    + ": " + failure);
        }
    }

    public static int declaredBoundCount() {
        return BOUNDS.size();
    }

    public static int sweptClassCount() {
        return SWEPT.size();
    }

    public static int boundedQueueFieldCount() {
        int count = 0;
        for (Class<?> type : SWEPT) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && field.getType() == BoundedQueue.class) {
                    count++;
                }
            }
        }
        return count;
    }
}
