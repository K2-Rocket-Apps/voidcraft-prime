package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The default behaviour of one ADR-0002 server tick.
 *
 * <p>This class is the executable form of Decision D2. Every phase does exactly
 * what the decision record says it does and nothing a later phase should own, so
 * a scenario is written as inputs plus assertions rather than as a hand-rolled
 * pipeline. It models the architecture, not gameplay: the power and shield
 * arithmetic here is the smallest thing that makes ordering observable.</p>
 */
public final class Sim {

    public record Config(int journalDetailPerShip,
                         int journalAggregatePerShip,
                         int journalGlobalDetail,
                         int journalGlobalAggregate,
                         int journalPerTickAppend,
                         int desiredStateCapacity,
                         int actionCapacity,
                         int perSessionSubmitLimit,
                         int outboundCapacity,
                         int resyncBufferCapacity,
                         int replayBudgetPerTick,
                         int topologyQueueCapacity,
                         int topologyCompletedCapacity,
                         int structureEventCapacity,
                         int interactionCapacity,
                         int stagedPlanCapacity,
                         int persistenceCapacity,
                         int ackCapacity,
                         int mutationBudget,
                         int structureEventBudget,
                         int solveCadenceTicks,
                         int indexBuildSteps,
                         int suspendedRetentionTicks,
                         int maxObservers) {

        public static Config standard() {
            // ackCapacity is 192 rather than 128 because the worst-case demand
            // counts two fence phases: 32 superseded + 16 validated + 2 * 64
            // evicted = 176.
            return new Config(8, 16, 64, 128, 64, 32, 32, 16, 8, 8, 4, 8, 16, 16, 16, 16, 16, 192,
                    8, 8, 20, 1, 6, 64);
        }
    }

    public record Hit(String id, long shipId, String region, long energy) {
    }

    public record ResolvedHit(String id, long shipId, String region, long absorbed, long leak) {
    }

    public record StructureEvent(long shipId, String field, long value, String region, String cause) {
    }

    public record Ack(long actorId, long sessionId, long incarnation, long sequence, String outcome) {

        String key() {
            return sessionId + ":" + incarnation + ":" + sequence;
        }
    }

    /** Exact aggregate version transition caused by one accepted command. */
    public record VersionChange(String aggregateId, long before, long after) {
    }

    public record ShipSnapshot(long shipId,
                               Map<String, Long> hull,
                               long hullVersion,
                               Map<String, Long> systems,
                               long systemVersion) {
    }

    public final Config config;
    public final TickEngine engine = new TickEngine();
    public final AuthoritativeState state;
    public final LifecycleRegistry lifecycle;
    public final CausalJournal journal;
    public final PhysicsBridge physics = new PhysicsBridge();
    public final TopologyJobs jobs;
    public final CommandPipeline commands;
    public final ReplicationBuilder replication;

    public final Set<Long> loadedShips = new TreeSet<>();
    public final Map<Long, Long> actuatorGenerations = new TreeMap<>();
    public final Map<String, Long> resourceAvailability = new TreeMap<>();

    private final BoundedQueue<StructureEvent> structureEvents;
    private final BoundedQueue<Hit> pendingInteractions;
    private final BoundedQueue<String> persistence;
    private final BoundedQueue<Ack> acks;
    private final Set<String> ackedThisTick = new LinkedHashSet<>();
    private final Map<Long, Integer> indexBuilds = new TreeMap<>();
    private final Map<Long, Long> lastSolvedTick = new TreeMap<>();
    private final Set<Long> awaitingPersistenceAck = new TreeSet<>();
    private final Set<Long> commandedShipsThisTick = new TreeSet<>();
    private final Set<Long> releaseAfterAck = new TreeSet<>();
    private final List<ResolvedHit> resolvedThisTick = new ArrayList<>();
    private final List<VersionChange> commandVersionsThisTick = new ArrayList<>();

    public int topologyJobSteps = 1;
    public boolean failNextPersistence;
    public long frameVersion;
    public long duplicateAcksRefused;
    private long admissionCursor;

    public PhysicsBridge.Ingest lastIngest = new PhysicsBridge.Ingest(List.of(), List.of());
    public CommandPipeline.Outcome lastCommands = new CommandPipeline.Outcome(List.of(), List.of());
    public List<TopologyJobs.Published> lastTopology = List.of();
    public List<ReplicationBuilder.Payload> lastPayloads = List.of();
    public List<AuthoritativeState.CommittedPlan> lastCommittedPlans = List.of();
    public int deferredInteractions;

    /** P3 examines at most this many envelopes per tick; part of the ack demand bound. */
    private static final int VALIDATION_BUDGET = 16;

    /**
     * Decision G4 permits a ship lifecycle transition in exactly two phases,
     * P0 and P8, and every departure from ACTIVE runs a fence that evicts and
     * acknowledges that ship's queued envelopes. So one tick can fence twice.
     */
    private static final int FENCE_PHASES_PER_TICK = 2;

    public Sim(Config config) {
        this.config = config;
        // Every envelope the tick answers needs an acknowledgement slot in the
        // same tick: superseded records drained in P3 (at most the desired-state
        // capacity), validated envelopes (at most the validation budget), and
        // fence evictions.
        //
        // The fence term is two full pairs of queues, not one. `submit` is
        // deliberately not phase-guarded — a real transport delivers on its own
        // thread, so the queues can be refilled between the P0 fence and the P8
        // fence of the same tick. Revision 5 counted the fence once, and a tick
        // that fenced in both phases owed 128 acknowledgements against a
        // declared worst case of 112; the model then aborted its own tick on
        // the SpecViolation below (review G, G-01).
        //
        // C1 promises an answer in the same tick, so a channel that can refuse
        // one is a specification hole, not backpressure.
        int fenceEvictions =
                FENCE_PHASES_PER_TICK * (config.desiredStateCapacity() + config.actionCapacity());
        int worstCaseAcksPerTick =
                config.desiredStateCapacity() + VALIDATION_BUDGET + fenceEvictions;
        if (config.ackCapacity() < worstCaseAcksPerTick) {
            throw new SpecViolation("acknowledgement capacity " + config.ackCapacity()
                    + " cannot answer the worst-case per-tick demand of " + worstCaseAcksPerTick
                    + " (superseded records + validation budget + fence evictions); C1 requires every "
                    + "answered envelope to receive its acknowledgement in the same tick");
        }
        this.state = new AuthoritativeState(config.stagedPlanCapacity());
        this.lifecycle = new LifecycleRegistry(4, 32, config.suspendedRetentionTicks());
        this.journal = new CausalJournal(config.journalDetailPerShip(), config.journalAggregatePerShip(),
                config.journalGlobalDetail(), config.journalGlobalAggregate(),
                config.journalPerTickAppend());
        this.jobs = new TopologyJobs(config.topologyQueueCapacity(), 2, config.topologyCompletedCapacity());
        this.commands = new CommandPipeline(config.desiredStateCapacity(), config.actionCapacity(),
                config.perSessionSubmitLimit(), VALIDATION_BUDGET);
        this.replication = new ReplicationBuilder(config.outboundCapacity(), config.resyncBufferCapacity(),
                config.replayBudgetPerTick(), config.maxObservers());
        this.structureEvents = new BoundedQueue<>("structure-events", config.structureEventCapacity(),
                BoundedQueue.Overflow.REJECT_NEW, null);
        this.pendingInteractions = new BoundedQueue<>("interactions", config.interactionCapacity(),
                BoundedQueue.Overflow.REJECT_NEW, null);
        this.persistence = new BoundedQueue<>("persistence", config.persistenceCapacity(),
                BoundedQueue.Overflow.COALESCE, record -> record.substring(0, record.indexOf('|')));
        this.acks = new BoundedQueue<>("acks", config.ackCapacity(), BoundedQueue.Overflow.REJECT_NEW, null);

        // Every declared kind carries its real application logic; the enum is
        // exactly the set of kinds this model applies. Acknowledgement follows
        // the handler having run, never registration alone.
        commands.registerHandler(CommandPipeline.CommandKind.SET_THROTTLE, command ->
                state.mutateSystem(engine, "ship:" + command.shipId(), "throttle",
                        command.envelope().arguments().getOrDefault("throttle", 0L),
                        "command:" + command.sequence()));
        commands.registerHandler(CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, command ->
                // A positive target passed the stage-9 existence-and-entitlement
                // check; target 0 clears the lock.
                state.mutateSystem(engine, "ship:" + command.shipId(), "lockedTarget",
                        command.envelope().targetId(), "command:" + command.sequence()));
        commands.assertHandlerCoverage();
        lifecycle.onFence(this::fenceShip);
    }

    public static Sim standard() {
        return new Sim(Config.standard());
    }

    /**
     * The single lifecycle fence: everything holding work for a ship gives it up
     * at once, and every envelope it drops is acknowledged with the reason that
     * actually applies.
     */
    private void fenceShip(long shipId) {
        physics.fenceShip(engine, shipId);
        jobs.fenceShip(engine, shipId);
        for (CommandPipeline.Envelope evicted : commands.fenceShip(engine, shipId)) {
            offerAck(new Ack(commands.actorFor(evicted), evicted.sessionId(), evicted.incarnation(),
                    evicted.sequence(), "REJECTED:" + CommandPipeline.Rejection.LIFECYCLE_INVALIDATED));
        }
        pendingInteractions.evictMatching(hit -> hit.shipId() == shipId);
        structureEvents.evictMatching(event -> event.shipId() == shipId);
        indexBuilds.remove(shipId);
        lastSolvedTick.remove(shipId);
        engine.record("FENCE_APPLIED", "ship=" + shipId + " queuedWorkInvalidated=true");
    }

    // ------------------------------------------------------------------
    // World setup and between-tick inputs
    // ------------------------------------------------------------------

    public void declareShip(long shipId, long hull, long shieldFore, long shieldAft) {
        state.declare("ship:" + shipId, false, Map.of(
                "throttle", 0L, "powerAvailable", 0L, "thrust", 0L,
                "shieldFore", shieldFore, "shieldAft", shieldAft));
        state.declare("hull:" + shipId, true, Map.of(
                "hullFore", hull, "hullAft", hull, "componentsOnline", 1L,
                "generatorsOnline", 2L, "thrustersOnline", 4L));
        loadedShips.add(shipId);
        actuatorGenerations.put(shipId, 1L);
    }

    public boolean queueStructureEvent(StructureEvent event) {
        return structureEvents.offer(event);
    }

    public boolean queueHit(Hit hit) {
        return pendingInteractions.offer(hit);
    }

    public List<String> persistenceQueue() {
        return persistence.view();
    }

    public List<Ack> acksForLastTick() {
        return acks.view();
    }

    public int pendingInteractionCount() {
        return pendingInteractions.size();
    }

    public int structureEventBacklog() {
        return structureEvents.size();
    }

    /**
     * Refuses a duplicate acknowledgement for the same session, incarnation, and
     * sequence. The deduplication key is recorded only after the bounded queue
     * has accepted the entry: revision 4 recorded it first, so a refused enqueue
     * left the key behind and the outcome was permanently lost with no retry
     * path. With the constructor's capacity bound the queue cannot refuse an
     * outcome the tick owes; if it ever does, the demand accounting is wrong and
     * silence would hide it.
     */
    private boolean offerAck(Ack ack) {
        if (ackedThisTick.contains(ack.key())) {
            duplicateAcksRefused++;
            engine.record("ACK_DUPLICATE_REFUSED", "session=" + ack.sessionId()
                    + " seq=" + ack.sequence() + " outcome=" + ack.outcome());
            return false;
        }
        if (!acks.offer(ack)) {
            throw new SpecViolation("acknowledgement queue refused an outcome despite the declared "
                    + "worst-case per-tick demand bound; the demand accounting in the constructor "
                    + "no longer matches the tick");
        }
        ackedThisTick.add(ack.key());
        return true;
    }

    // ------------------------------------------------------------------
    // The tick
    // ------------------------------------------------------------------

    public void tick(Map<Phase, Runnable> before, Map<Phase, Runnable> after) {
        Map<Phase, Runnable> plan = TickEngine.workPlan();
        for (Phase phase : Phase.values()) {
            Runnable pre = before == null ? null : before.get(phase);
            Runnable post = after == null ? null : after.get(phase);
            plan.put(phase, () -> {
                if (pre != null) {
                    pre.run();
                }
                defaultWork(phase);
                if (post != null) {
                    post.run();
                }
            });
        }
        engine.runTick(plan);
    }

    public void tick() {
        tick(null, null);
    }

    private void defaultWork(Phase phase) {
        switch (phase) {
            case P0_RECONCILE_LIFECYCLE -> p0();
            case P1_INGEST_PHYSICS_RESULTS -> p1();
            case P2_APPLY_STRUCTURE_EVENTS -> p2();
            case P3_INGEST_COMMANDS -> p3();
            case P4_PUBLISH_TOPOLOGY -> p4();
            case P5_SOLVE_POWER -> p5();
            case P6_SOLVE_SYSTEMS -> p6();
            case P7_RESOLVE_INTERACTIONS -> p7();
            case P8_COMMIT -> p8();
            case P9_DERIVE_REPLICATION -> p9();
            case P10_PERSIST_AND_PUBLISH -> p10();
        }
    }

    private void p0() {
        acks.drain();
        ackedThisTick.clear();
        commandVersionsThisTick.clear();
        commandedShipsThisTick.clear();
        lastCommands = new CommandPipeline.Outcome(List.of(), List.of());
        lifecycle.reconcileLoadedSet(engine, loadedShips, shipId -> state.exists("ship:" + shipId));
        lifecycle.enforceDeadlines(engine, loadedShips);
        for (Map.Entry<Long, LifecycleRegistry.Record> record : lifecycle.records().entrySet()) {
            long shipId = record.getKey();
            if (record.getValue().state() != LifecycleRegistry.State.DISCOVERED
                    || indexBuilds.containsKey(shipId)) {
                continue;
            }
            if (!state.exists("ship:" + shipId)) {
                // Discovered with no persisted state to rehydrate from. Building
                // an index over nothing, or letting a solver reach a ship whose
                // aggregates do not exist, is how revision 3 crashed the tick.
                lifecycle.transition(engine, shipId, LifecycleRegistry.State.MISSING,
                        "no rehydration source for a rediscovered ship");
                continue;
            }
            indexBuilds.put(shipId, config.indexBuildSteps());
            engine.record("INDEX_BUILD_STARTED", "ship=" + shipId
                    + " steps=" + config.indexBuildSteps());
        }
    }

    private void p1() {
        lastIngest = physics.ingest(engine, lifecycle, actuatorGenerations);
    }

    private void p2() {
        int examined = 0;
        List<StructureEvent> deferred = new ArrayList<>();
        while (examined < config.structureEventBudget()) {
            StructureEvent event = structureEvents.poll();
            if (event == null) {
                break;
            }
            examined++;
            if (lifecycle.state(event.shipId()) != LifecycleRegistry.State.ACTIVE) {
                engine.record("STRUCTURE_EVENT_DEFERRED", "ship=" + event.shipId() + " field=" + event.field());
                deferred.add(event);
                continue;
            }
            state.mutateStructural(engine, "hull:" + event.shipId(), event.field(), event.value(), event.cause());
            state.markStructureDirty(engine, event.region());
        }
        for (int index = deferred.size() - 1; index >= 0; index--) {
            if (!structureEvents.requeue(deferred.get(index))) {
                throw new SpecViolation("a deferred structure event could not be returned despite the "
                        + "bounded examined-work budget");
            }
        }
        if (structureEvents.size() > 0) {
            engine.record("STRUCTURE_EVENT_BACKLOG", structureEvents.size() + " events deferred by the budget");
        }
    }

    private void p3() {
        lastCommands = commands.validate(engine, lifecycle, state, resourceAvailability);
        for (CommandPipeline.Command accepted : lastCommands.accepted()) {
            commandedShipsThisTick.add(accepted.shipId());
        }
        int rejections = 0;
        for (CommandPipeline.Rejected rejected : lastCommands.rejected()) {
            offerAck(new Ack(rejected.actorId(), rejected.envelope().sessionId(),
                    rejected.envelope().incarnation(), rejected.envelope().sequence(),
                    "REJECTED:" + rejected.reason()));
            rejections++;
        }
        if (rejections > 0) {
            // One summary entry rather than one per rejection: a client that can
            // make the server write an unbounded number of journal entries has
            // found an amplifier, not a diagnostic.
            journal.append(engine, 0L, 0L, "command-rejections", "tick=" + engine.tick(),
                    "command", "-", Map.of(), Map.of(), "count=" + rejections,
                    Set.of(CausalJournal.Consumer.DIAGNOSTIC), CausalJournal.Severity.INFO);
        }
    }

    private void p4() {
        lastTopology = jobs.publishCompleted(engine, lifecycle, state);
        Map<String, Long> dirty = state.takeDirtyRegions(engine);
        for (Map.Entry<String, Long> region : dirty.entrySet()) {
            long shipId = shipIdOfRegion(region.getKey());
            if (lifecycle.state(shipId) != LifecycleRegistry.State.ACTIVE) {
                // Keep the obligation: the ship may come back, and a rebuild that
                // is simply forgotten is stale topology with no diagnostic.
                state.requeueDirtyRegion(engine, region.getKey(), region.getValue(), "ship-not-active");
                continue;
            }
            if (jobs.isRegionInFlight(shipId, region.getKey())) {
                state.requeueDirtyRegion(engine, region.getKey(), region.getValue(), "already-in-flight");
                continue;
            }
            if (!jobs.enqueue(engine, lifecycle, state, shipId, region.getKey(), topologyJobSteps)) {
                state.requeueDirtyRegion(engine, region.getKey(), region.getValue(), "queue-full");
            }
        }
    }

    private Set<Long> workingSet() {
        Set<Long> dirtyShips = state.shipsDirtyThisTick(engine);
        Set<Long> working = new LinkedHashSet<>();
        for (long shipId : lifecycle.activeIds()) {
            long last = lastSolvedTick.getOrDefault(shipId, Long.MIN_VALUE);
            boolean stale = last == Long.MIN_VALUE || engine.tick() - last >= config.solveCadenceTicks();
            if (dirtyShips.contains(shipId) || commandedShipsThisTick.contains(shipId) || stale
                    || !pendingInteractionsFor(shipId).isEmpty()) {
                working.add(shipId);
            }
        }
        return working;
    }

    private List<Hit> pendingInteractionsFor(long shipId) {
        List<Hit> matching = new ArrayList<>();
        for (Hit hit : pendingInteractions.view()) {
            if (hit.shipId() == shipId) {
                matching.add(hit);
            }
        }
        return matching;
    }

    private void p5() {
        Set<Long> working = workingSet();
        for (long shipId : working) {
            long generators = state.read(engine, "hull:" + shipId, "generatorsOnline", 0L);
            state.mutateSystem(engine, "ship:" + shipId, "powerAvailable", generators * 100L, "generation");
        }
        engine.record("WORKING_SET", "solved=" + working.size() + " active=" + lifecycle.activeIds().size());
    }

    private void p6() {
        for (CommandPipeline.Command accepted : lastCommands.accepted()) {
            String aggregateId = "ship:" + accepted.shipId();
            long before = state.version(aggregateId);
            commands.handle(accepted);
            commandVersionsThisTick.add(new VersionChange(
                    aggregateId, before, state.version(aggregateId)));
        }
        for (long shipId : workingSet()) {
            long throttle = state.read(engine, "ship:" + shipId, "throttle", 0L);
            long power = state.read(engine, "ship:" + shipId, "powerAvailable", 0L);
            long thrusters = state.read(engine, "hull:" + shipId, "thrustersOnline", 0L);
            state.mutateSystem(engine, "ship:" + shipId, "thrust",
                    power > 0 ? throttle * thrusters : 0L, "allocation");
            lastSolvedTick.put(shipId, engine.tick());
        }
    }

    private void p7() {
        resolvedThisTick.clear();
        deferredInteractions = 0;

        List<Hit> ordered = new ArrayList<>(pendingInteractions.drain());
        ordered.sort((left, right) -> {
            // Deterministic, but rotated each tick so the lowest ship id cannot
            // permanently monopolise the forward-progress admission slot.
            long leftRank = rotatedRank(left.shipId());
            long rightRank = rotatedRank(right.shipId());
            int byShip = Long.compare(leftRank, rightRank);
            return byShip != 0 ? byShip : left.id().compareTo(right.id());
        });
        admissionCursor++;

        Map<String, Long> runningShields = new TreeMap<>();
        Map<String, Long> runningHull = new TreeMap<>();
        Map<Long, Long> runningThrusters = new TreeMap<>();
        int budgetLeft = config.mutationBudget();
        boolean admittedAny = false;
        boolean budgetExhausted = false;

        for (Hit hit : ordered) {
            if (lifecycle.state(hit.shipId()) != LifecycleRegistry.State.ACTIVE) {
                engine.record("INTERACTION_DROPPED", "hit=" + hit.id() + " reason=ship-not-active");
                continue;
            }
            String shieldField = "fore".equals(hit.region()) ? "shieldFore" : "shieldAft";
            String hullField = "fore".equals(hit.region()) ? "hullFore" : "hullAft";
            long charge = runningShields.computeIfAbsent(hit.shipId() + ":" + shieldField,
                    key -> state.read(engine, "ship:" + hit.shipId(), shieldField, 0L));
            long absorbed = Math.min(charge, hit.energy());
            long leak = hit.energy() - absorbed;

            List<AuthoritativeState.Intent> intents = new ArrayList<>();
            intents.add(new AuthoritativeState.Intent("ship:" + hit.shipId(), shieldField, charge - absorbed));
            long hullRemaining = -1L;
            long thrustersLeft = -1L;
            if (leak > 0) {
                long hull = runningHull.computeIfAbsent(hit.shipId() + ":" + hullField,
                        key -> state.read(engine, "hull:" + hit.shipId(), hullField, 0L));
                hullRemaining = Math.max(0L, hull - leak);
                intents.add(new AuthoritativeState.Intent("hull:" + hit.shipId(), hullField, hullRemaining));
                if (hullRemaining == 0L) {
                    long thrusters = runningThrusters.computeIfAbsent(hit.shipId(),
                            key -> state.read(engine, "hull:" + hit.shipId(), "thrustersOnline", 0L));
                    thrustersLeft = Math.max(0L, thrusters - 1L);
                    intents.add(new AuthoritativeState.Intent("hull:" + hit.shipId(), "thrustersOnline",
                            thrustersLeft));
                }
            }

            if (admittedAny && (budgetExhausted || intents.size() > budgetLeft)) {
                deferredInteractions++;
                if (!pendingInteractions.requeue(hit)) {
                    engine.record("INTERACTION_LOST", "hit=" + hit.id() + " reason=queue-full-on-requeue");
                }
                engine.record("INTERACTION_DEFERRED", "hit=" + hit.id() + " needs=" + intents.size()
                        + " budgetLeft=" + budgetLeft);
                continue;
            }
            if (intents.size() > budgetLeft) {
                engine.record("INTERACTION_ADMITTED_OVER_BUDGET", "hit=" + hit.id()
                        + " needs=" + intents.size() + " budget=" + config.mutationBudget()
                        + " reason=forward-progress-guarantee");
            }

            AuthoritativeState.Plan plan = new AuthoritativeState.Plan("plan:" + hit.id(), hit.shipId(),
                    lifecycle.epoch(hit.shipId()), "hit:" + hit.id(), List.copyOf(intents));
            if (!state.stagePlan(engine, plan)) {
                deferredInteractions++;
                pendingInteractions.requeue(hit);
                continue;
            }
            if (intents.size() >= budgetLeft) {
                budgetExhausted = true;
            } else {
                budgetLeft -= intents.size();
            }
            admittedAny = true;
            runningShields.put(hit.shipId() + ":" + shieldField, charge - absorbed);
            if (hullRemaining >= 0) {
                runningHull.put(hit.shipId() + ":" + hullField, hullRemaining);
            }
            if (thrustersLeft >= 0) {
                runningThrusters.put(hit.shipId(), thrustersLeft);
            }
            resolvedThisTick.add(new ResolvedHit(hit.id(), hit.shipId(), hit.region(), absorbed, leak));
            engine.record("INTERACTION_RESOLVED", "hit=" + hit.id() + " ship=" + hit.shipId()
                    + " region=" + hit.region() + " absorbed=" + absorbed + " leak=" + leak);
        }
    }

    /**
     * Rank of a ship within the sorted active set, rotated by the tick cursor.
     *
     * <p>Revision 3 rotated the raw runtime id modulo {@code 2N+1}. Any two
     * active ships whose ids were congruent under that modulus shared a rank for
     * every cursor value, and the tie-break fell through to the interaction id —
     * total, stable, attacker-selectable starvation, which is the option this
     * record's rejected-options table already refuses. Rotating the ship's
     * <em>index</em> in the sorted active set is collision-free by construction
     * and gives every active ship the first slot exactly once every N ticks.</p>
     */
    private long rotatedRank(long shipId) {
        List<Long> active = new ArrayList<>(new TreeSet<>(lifecycle.activeIds()));
        int size = active.size();
        if (size == 0) {
            return 0L;
        }
        int index = active.indexOf(shipId);
        if (index < 0) {
            return size;
        }
        return Math.floorMod(index - admissionCursor, (long) size);
    }

    private void p8() {
        lastCommittedPlans = state.commitStagedPlans(engine, lifecycle);

        Map<String, AuthoritativeState.CommittedPlan> committedById = new LinkedHashMap<>();
        for (AuthoritativeState.CommittedPlan plan : lastCommittedPlans) {
            committedById.put(plan.planId(), plan);
        }

        if (commandVersionsThisTick.size() != lastCommands.accepted().size()) {
            throw new SpecViolation("accepted command/version evidence count mismatch");
        }
        for (int index = 0; index < lastCommands.accepted().size(); index++) {
            CommandPipeline.Command accepted = lastCommands.accepted().get(index);
            if (!offerAck(new Ack(accepted.actorId(), accepted.envelope().sessionId(),
                    accepted.envelope().incarnation(), accepted.sequence(), "APPLIED"))) {
                continue;
            }
            journal.append(engine, accepted.shipId(), 0L, "command",
                    "seq=" + accepted.sequence() + "/" + accepted.kind(), "command", "-",
                    Map.of(commandVersionsThisTick.get(index).aggregateId(),
                            commandVersionsThisTick.get(index).before()),
                    Map.of(commandVersionsThisTick.get(index).aggregateId(),
                            commandVersionsThisTick.get(index).after()),
                    "applied",
                    // A command being applied is not itself a presentation event:
                    // its acknowledgement answers the actor, and its effects are
                    // what the crew sees. Marking it PRESENTATION would put an
                    // ordinary helm input on the same stream as a hull breach.
                    Set.of(CausalJournal.Consumer.DIAGNOSTIC),
                    CausalJournal.Severity.INFO);
        }

        for (ResolvedHit hit : resolvedThisTick) {
            AuthoritativeState.CommittedPlan committed = committedById.get("plan:" + hit.id());
            if (committed == null) {
                engine.record("OUTCOME_NOT_JOURNALLED", "hit=" + hit.id() + " reason=plan-not-committed");
                continue;
            }
            // Only the aggregates this plan actually moved, not a copy of every
            // active ship's versions.
            String systemAggregate = "ship:" + hit.shipId();
            Map<String, Long> before = Map.of(systemAggregate,
                    committed.versionsBefore().get(systemAggregate));
            Map<String, Long> after = Map.of(systemAggregate,
                    committed.versionsAfter().get(systemAggregate));
            CausalJournal.Entry root = journal.append(engine, hit.shipId(), 0L, "weapon-hit", hit.id(),
                    "shields", hit.region(), before, after,
                    "absorbed=" + hit.absorbed() + " leak=" + hit.leak(),
                    Set.of(CausalJournal.Consumer.PRESENTATION, CausalJournal.Consumer.DIAGNOSTIC),
                    hit.leak() > 0 ? CausalJournal.Severity.CRITICAL : CausalJournal.Severity.WARNING);
            if (hit.leak() > 0) {
                String hullAggregate = "hull:" + hit.shipId();
                journal.append(engine, hit.shipId(), root.sequence(), "penetration", hit.id(),
                        "hull", hit.region(),
                        Map.of(hullAggregate, committed.versionsBefore().get(hullAggregate)),
                        Map.of(hullAggregate, committed.versionsAfter().get(hullAggregate)),
                        "hullDamage=" + hit.leak(),
                        Set.of(CausalJournal.Consumer.PRESENTATION, CausalJournal.Consumer.TASK,
                                CausalJournal.Consumer.ALERT),
                        CausalJournal.Severity.CRITICAL);
                state.markStructureDirty(engine, hit.region() + ":ship" + hit.shipId());
                actuatorGenerations.merge(hit.shipId(), 1L, Long::sum);
            }
        }
        resolvedThisTick.clear();

        for (Map.Entry<Long, Integer> build : new TreeMap<>(indexBuilds).entrySet()) {
            int remaining = build.getValue() - 1;
            if (remaining <= 0) {
                indexBuilds.remove(build.getKey());
                if (lifecycle.state(build.getKey()) == LifecycleRegistry.State.DISCOVERED) {
                    lifecycle.indexBuildPublished(engine, build.getKey());
                }
            } else {
                indexBuilds.put(build.getKey(), remaining);
            }
        }

        for (long shipId : new TreeSet<>(awaitingPersistenceAck)) {
            if (lifecycle.state(shipId) != LifecycleRegistry.State.QUIESCING) {
                awaitingPersistenceAck.remove(shipId);
                continue;
            }
            awaitingPersistenceAck.remove(shipId);
            if (failNextPersistence) {
                failNextPersistence = false;
                lifecycle.persistenceFailed(engine, shipId, "simulated write failure");
            } else {
                lifecycle.persistenceAcknowledged(engine, shipId);
                releaseAfterAck.add(shipId);
            }
        }
    }

    private void p9() {
        Set<String> dirty = state.dirtyAggregatesThisTick(engine);
        List<CausalJournal.Entry> entries = journal.entriesForTick(engine, engine.tick());
        // A client-facing entry the per-tick bound dropped will never reach any
        // observer through a delta; the affected observers must resync instead
        // of being left believing nothing happened.
        for (long shipId : journal.clientFacingDroppedShips(engine, engine.tick())) {
            replication.flagResyncForShip(engine, shipId);
        }
        lastPayloads = replication.derive(engine, state, dirty, entries);
        for (Ack ack : acks.view()) {
            engine.record("COMMAND_ACK", "actor=" + ack.actorId() + " session=" + ack.sessionId()
                    + " incarnation=" + ack.incarnation() + " seq=" + ack.sequence()
                    + " outcome=" + ack.outcome());
        }
    }

    private void p10() {
        for (long shipId : lifecycle.activeIds()) {
            persistence.offer(shipId + "|t" + engine.tick()
                    + ":structuralVersion=" + state.version("hull:" + shipId)
                    + ":systemVersion=" + state.version("ship:" + shipId));
            if (engine.quiescing()) {
                continue;
            }
            frameVersion++;
            physics.publishCommandFrame(engine, new PhysicsBridge.ActuatorFrame(
                    shipId, lifecycle.epoch(shipId), frameVersion, engine.tick(),
                    actuatorGenerations.getOrDefault(shipId, 1L),
                    List.of(state.committedRead(engine, "ship:" + shipId, "thrust", 0L) * 1.0, 0.0, 0.0)));
        }
        for (Map.Entry<Long, LifecycleRegistry.Record> record : lifecycle.records().entrySet()) {
            if (record.getValue().state() == LifecycleRegistry.State.QUIESCING
                    && awaitingPersistenceAck.add(record.getKey())) {
                persistence.offer(record.getKey() + "|final:t" + engine.tick()
                        + ":structuralVersion=" + state.version("hull:" + record.getKey()));
                engine.record("PERSIST_PENDING", "ship=" + record.getKey() + " finalSnapshotEnqueued");
            }
        }
        // Derived state is released as soon as the write is acknowledged; the
        // compact domain state stays for the rehydration window and is released
        // when the record is retired.
        for (long shipId : new TreeSet<>(releaseAfterAck)) {
            journal.release(engine, shipId);
            releaseAfterAck.remove(shipId);
        }
        for (long shipId : lifecycle.takeRetiredForRelease()) {
            state.releaseShip(engine, shipId);
            journal.release(engine, shipId);
            actuatorGenerations.remove(shipId);
            physics.releaseShip(engine, shipId);
        }
        state.clearTickDirty(engine);
        engine.record("METRICS", "commands=" + commands.metrics()
                + " topology=" + jobs.metrics()
                + " journal=" + journal.metrics()
                + " state=" + state.metrics());
    }

    // ------------------------------------------------------------------
    // Save and restart
    // ------------------------------------------------------------------

    public List<ShipSnapshot> exportSnapshot() {
        List<ShipSnapshot> snapshot = new ArrayList<>();
        for (long shipId : new TreeSet<>(loadedShips)) {
            snapshot.add(new ShipSnapshot(shipId,
                    state.fieldsOf("hull:" + shipId), state.version("hull:" + shipId),
                    state.fieldsOf("ship:" + shipId), state.version("ship:" + shipId)));
        }
        return List.copyOf(snapshot);
    }

    public static Sim restore(Config config, List<ShipSnapshot> snapshot) {
        Sim restored = new Sim(config);
        for (ShipSnapshot ship : snapshot) {
            restored.state.declareWithVersion("hull:" + ship.shipId(), true, ship.hull(), ship.hullVersion());
            restored.state.declareWithVersion("ship:" + ship.shipId(), false, ship.systems(),
                    ship.systemVersion());
            restored.loadedShips.add(ship.shipId());
            restored.actuatorGenerations.put(ship.shipId(), 1L);
        }
        return restored;
    }

    // ------------------------------------------------------------------
    // Operator actions
    // ------------------------------------------------------------------

    public void unload(long shipId) {
        loadedShips.remove(shipId);
    }

    public boolean awaitingPersistence(long shipId) {
        return awaitingPersistenceAck.contains(shipId);
    }

    public List<String> queueMetrics() {
        List<String> lines = new ArrayList<>();
        lines.add(structureEvents.metrics());
        lines.add(pendingInteractions.metrics());
        lines.add(persistence.metrics());
        lines.add(acks.metrics());
        lines.add(commands.metrics());
        lines.add(jobs.metrics());
        lines.addAll(replication.metrics());
        lines.addAll(physics.metrics());
        lines.add(journal.metrics());
        return List.copyOf(lines);
    }


    private static long shipIdOfRegion(String region) {
        int marker = region.lastIndexOf("ship");
        if (marker < 0) {
            throw new SpecViolation("dirty region '" + region
                    + "' does not name its ship; every derived work item must carry its owner");
        }
        return Long.parseLong(region.substring(marker + 4));
    }
}
