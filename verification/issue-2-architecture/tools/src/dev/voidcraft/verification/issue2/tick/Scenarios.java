package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The scenario walkthroughs, race analyses, and adversarial checks that Issue #2
 * requires, executed against the ADR-0002 tick model.
 */
public final class Scenarios {

    public record Result(String name, String requirement, List<String> checks, List<String> trace) {
    }

    private Scenarios() {
    }

    public static List<Result> all() {
        List<Result> results = new ArrayList<>();
        results.add(command());
        results.add(flight());
        results.add(weaponHit());
        results.add(topologyChange());
        results.add(saveRestart());
        results.add(disconnectReconnect());
        results.add(raceLifecycleDuringTick());
        results.add(raceUnloadDuringPhysics());
        results.add(raceUnloadDuringTopologyJob());
        results.add(raceSplitAndDimensionChange());
        results.add(journalRetention());
        results.add(idleCost());
        results.add(retentionAndRelease());
        results.add(abuseResistance());
        results.add(adversarialInvariants());
        results.add(budgetAndBackpressure());
        results.add(revisionSixRegressions());
        return List.copyOf(results);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static long openHelm(Sim sim, long sessionId, long actorId, long shipId,
                                 CommandPipeline.CommandKind... granted) {
        CommandPipeline.Session session = sim.commands.openSession(sessionId, actorId,
                CommandPipeline.ActorKind.PLAYER, Set.of(shipId));
        for (CommandPipeline.CommandKind kind : granted) {
            sim.commands.grant(actorId, kind.name());
        }
        sim.commands.claimLease(shipId, "helm", sessionId, session.incarnation());
        return session.incarnation();
    }

    private static CommandPipeline.Envelope throttle(Sim sim, long sessionId, long incarnation,
                                                     long sequence, long shipId, long value) {
        return new CommandPipeline.Envelope(sessionId, incarnation, sequence,
                CommandPipeline.CommandKind.SET_THROTTLE, shipId, "helm", 0L,
                Map.of("throttle", value));
    }

    private static void activate(Sim sim, long shipId) {
        for (int guard = 0; guard < 8 && sim.lifecycle.state(shipId) != LifecycleRegistry.State.ACTIVE; guard++) {
            sim.tick();
        }
    }

    private static Sim.Config config(int mutationBudget, int interactionCapacity, int detailPerShip,
                                     int aggregatePerShip, int globalDetail, int globalAggregate,
                                     int submitLimit, int indexBuildSteps) {
        return new Sim.Config(detailPerShip, aggregatePerShip, globalDetail, globalAggregate, 64,
                32, 32, submitLimit, 8, 8, 4, 8, 16, 16, interactionCapacity, 16, 16, 192,
                mutationBudget, 8, 20, indexBuildSteps, 6, 64);
    }

    private static Sim.Config fixtureConfig(int desiredCapacity, int actionCapacity,
                                            int outboundCapacity, int maxObservers,
                                            int detailCapacity, int aggregateCapacity,
                                            int globalAggregateCapacity, int submitLimit) {
        return new Sim.Config(detailCapacity, aggregateCapacity, 64, globalAggregateCapacity, 64,
                desiredCapacity, actionCapacity, submitLimit, outboundCapacity, 8, 4, 8, 16, 16,
                16, 16, 16, 192, 8, 8, 20, 1, 6, maxObservers);
    }

    /**
     * Queues one desired-state and one action envelope for each ship in the
     * range, spread across the crew's sessions.
     *
     * <p>One ship per entry is deliberate: the desired-state queue coalesces per
     * ship, so a single ship cannot fill it however many envelopes it sends.
     * Several sessions are deliberate too: the per-session submission limit is
     * sixteen envelopes per window, so no single session can fill a sixty-four
     * slot pair of queues either.</p>
     */
    private static void fillBothQueues(Sim sim, List<CommandPipeline.Session> crew, long fromShip,
                                       long toShip, long[] nextSequence) {
        long shipsPerSession = Math.max(1L, (toShip - fromShip + 1) / crew.size());
        for (long shipId = fromShip; shipId <= toShip; shipId++) {
            int index = (int) Math.min(crew.size() - 1L, (shipId - fromShip) / shipsPerSession);
            CommandPipeline.Session session = crew.get(index);
            sim.commands.submit(new CommandPipeline.Envelope(session.sessionId(),
                    session.incarnation(), nextSequence[0]++,
                    CommandPipeline.CommandKind.SET_THROTTLE, shipId, "helm", 0L,
                    Map.of("throttle", 3L)));
            sim.commands.submit(new CommandPipeline.Envelope(session.sessionId(),
                    session.incarnation(), nextSequence[0]++,
                    CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, shipId, "helm", 0L, Map.of()));
        }
    }

    /**
     * Drives the complete acknowledgement demand: 64 P0 fence outcomes, 32
     * recorded supersessions, 16 validations, and 64 P8 fence outcomes.
     */
    private static void verifyFullAckDemand(Check check) {
        Sim witness = Sim.standard();
        Set<Long> fleet = new java.util.TreeSet<>();
        for (long shipId = 1L; shipId <= 64L; shipId++) {
            witness.declareShip(shipId, 100L, 50L, 50L);
            fleet.add(shipId);
        }
        for (int guard = 0; guard < 10; guard++) {
            witness.tick();
        }

        List<CommandPipeline.Session> firstCrew = new ArrayList<>();
        for (long sessionId = 10L; sessionId < 14L; sessionId++) {
            firstCrew.add(witness.commands.openSession(
                    sessionId, 100L + sessionId, CommandPipeline.ActorKind.PLAYER, fleet));
        }
        long[] firstSequences = {1L};
        fillBothQueues(witness, firstCrew, 1L, 32L, firstSequences);

        List<CommandPipeline.Session> middleCrew = new ArrayList<>();
        List<CommandPipeline.Session> finalCrew = new ArrayList<>();
        long[] middleSequences = {1L};
        long[] finalSequences = {1L, 1L, 1L, 1L};
        Map<Phase, Runnable> before = new EnumMap<>(Phase.class);
        Map<Phase, Runnable> after = new EnumMap<>(Phase.class);
        before.put(Phase.P0_RECONCILE_LIFECYCLE, () -> {
            for (long shipId = 1L; shipId <= 32L; shipId++) {
                witness.unload(shipId);
            }
        });
        after.put(Phase.P0_RECONCILE_LIFECYCLE, () -> {
            for (long sessionId = 20L; sessionId < 24L; sessionId++) {
                middleCrew.add(witness.commands.openSession(
                        sessionId, 100L + sessionId, CommandPipeline.ActorKind.PLAYER, fleet));
            }
            for (long shipId = 33L; shipId <= 64L; shipId++) {
                int crewIndex = (int) ((shipId - 33L) / 8L);
                CommandPipeline.Session session = middleCrew.get(crewIndex);
                witness.commands.submit(new CommandPipeline.Envelope(
                        session.sessionId(), session.incarnation(), middleSequences[0]++,
                        CommandPipeline.CommandKind.SET_THROTTLE, shipId, "helm", 0L,
                        Map.of("throttle", 1L)));
                witness.commands.submit(new CommandPipeline.Envelope(
                        session.sessionId(), session.incarnation(), middleSequences[0]++,
                        CommandPipeline.CommandKind.SET_THROTTLE, shipId, "helm", 0L,
                        Map.of("throttle", 2L)));
            }
        });
        after.put(Phase.P3_INGEST_COMMANDS, () -> {
            for (long sessionId = 30L; sessionId < 34L; sessionId++) {
                finalCrew.add(witness.commands.openSession(
                        sessionId, 100L + sessionId, CommandPipeline.ActorKind.PLAYER, fleet));
            }
            for (long shipId = 33L; shipId <= 48L; shipId++) {
                int crewIndex = (int) ((shipId - 33L) % 4L);
                CommandPipeline.Session session = finalCrew.get(crewIndex);
                witness.commands.submit(new CommandPipeline.Envelope(
                        session.sessionId(), session.incarnation(), finalSequences[crewIndex]++,
                        CommandPipeline.CommandKind.SET_THROTTLE, shipId, "helm", 0L,
                        Map.of("throttle", 3L)));
                witness.commands.submit(new CommandPipeline.Envelope(
                        session.sessionId(), session.incarnation(), finalSequences[crewIndex]++,
                        CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, shipId, "helm", 0L, Map.of()));
            }
            for (long shipId = 49L; shipId <= 64L; shipId++) {
                int crewIndex = (int) ((shipId - 49L) % 4L);
                CommandPipeline.Session session = finalCrew.get(crewIndex);
                witness.commands.submit(new CommandPipeline.Envelope(
                        session.sessionId(), session.incarnation(), finalSequences[crewIndex]++,
                        CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, shipId, "helm", 0L, Map.of()));
            }
        });
        before.put(Phase.P8_COMMIT, () -> {
            for (long shipId = 33L; shipId <= 64L; shipId++) {
                witness.lifecycle.transition(witness.engine, shipId,
                        LifecycleRegistry.State.MISSING, "second fence in full acknowledgement witness");
            }
        });

        witness.tick(before, after);
        check.equal(witness.acksForLastTick().size(), 176,
                "the full demand witness answers 64 P0 fence + 32 supersessions + 16 validations "
                        + "+ 64 P8 fence = 176 envelopes");
    }

    // ------------------------------------------------------------------
    // Required scenario walkthroughs
    // ------------------------------------------------------------------

    private static Result command() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "helm", Set.of("thrust", "throttle")));
        activate(sim, 1L);
        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.ACTIVE,
                "a newly loaded ship becomes ACTIVE only after its index build publishes");

        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        long other = sim.commands.openSession(901L, 11L, CommandPipeline.ActorKind.NPC, Set.of(1L))
                .incarnation();
        sim.commands.grant(11L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        check.that(!sim.commands.claimLease(1L, "helm", 901L, other),
                "a second actor cannot take a held control lease");

        sim.commands.submit(throttle(sim, 900L, incarnation, 1L, 1L, 5L));
        sim.commands.submit(throttle(sim, 901L, other, 1L, 1L, 9L));

        sim.tick();
        long tick = sim.engine.tick();
        Trace trace = sim.engine.trace();

        check.equal(sim.lastCommands.accepted().size(), 1, "exactly one command is accepted");
        check.equal(sim.lastCommands.rejected().get(0).reason(), CommandPipeline.Rejection.NO_CONTROL_LEASE,
                "the leaseless actor is rejected with NO_CONTROL_LEASE");
        check.equal(trace.phaseOf(tick, "RECONCILE_LOADED_SET"), Phase.P0_RECONCILE_LIFECYCLE,
                "lifecycle is reconciled before anything else in the tick observes it");
        check.equal(trace.phaseOf(tick, "COMMAND_ACCEPTED"), Phase.P3_INGEST_COMMANDS,
                "commands are validated in P3, after lifecycle and structure have settled");
        check.equal(trace.phaseOf(tick, "ship:1.throttle=5"), Phase.P6_SOLVE_SYSTEMS,
                "an accepted throttle takes effect in P6");
        check.equal(trace.phaseOf(tick, "cause=command/seq=1"), Phase.P8_COMMIT,
                "the command's causal journal entry is written in P8");
        check.equal(trace.phaseOf(tick, "COMMAND_ACK"), Phase.P9_DERIVE_REPLICATION,
                "acknowledgements are derived in P9");
        check.equal(trace.phaseOf(tick, "PHYSICS_COMMAND_PUBLISHED"), Phase.P10_PERSIST_AND_PUBLISH,
                "the actuator frame is published in P10");
        check.that(trace.indexOfInTick(tick, "COMMAND_ACCEPTED")
                        < trace.indexOfInTick(tick, "ship:1.throttle=5"),
                "validation precedes the state change it authorises");
        check.equal(sim.acksForLastTick().size(), 2,
                "every submitted command is answered in the same tick: none is silently dropped");
        check.equal(sim.state.read(sim.engine, "ship:1", "thrust", -1L), 20L,
                "thrust is throttle 5 times the four surviving thrusters");

        long outsider = sim.commands.openSession(902L, 12L, CommandPipeline.ActorKind.PLAYER, Set.of())
                .incarnation();
        sim.commands.grant(12L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        sim.commands.submit(throttle(sim, 902L, outsider, 1L, 1L, 3L));
        sim.commands.submit(new CommandPipeline.Envelope(902L, outsider, 2L,
                CommandPipeline.CommandKind.SET_THROTTLE, 4242L, "helm", 0L, Map.of("throttle", 3L)));
        sim.tick();
        check.equal(sim.lastCommands.rejected().size(), 2, "both outsider commands are refused");
        check.equal(sim.lastCommands.rejected().get(0).reason(),
                CommandPipeline.Rejection.NOT_AUTHENTICATED,
                "membership refusal for a real ship is exactly NOT_AUTHENTICATED");
        check.equal(sim.lastCommands.rejected().get(0).reason(),
                sim.lastCommands.rejected().get(1).reason(),
                "a non-member gets the same reason for a real ship and an invented one, so membership "
                        + "checks cannot be used to discover which ships exist");

        return new Result("command",
                "Issue #2 required walkthrough: command against the tick phases",
                check.passed(), trace.render());
    }

    private static Result flight() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);

        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        sim.commands.submit(throttle(sim, 900L, incarnation, 1L, 1L, 3L));
        sim.tick();
        long publishedFrame = sim.frameVersion;

        for (int step = 1; step <= 6; step++) {
            sim.physics.physicsStep(1L, step, step * 1.5, 0.75);
        }
        sim.tick();
        long tick = sim.engine.tick();
        Trace trace = sim.engine.trace();

        check.equal(sim.lastIngest.accepted().size(), 1,
                "only the newest surviving result frame per ship reaches the domain");
        check.equal(sim.lastIngest.accepted().get(0).physTickIndex(), 6L,
                "the newest physics step wins; older steps are superseded, not replayed");
        check.equal(sim.lastIngest.accepted().get(0).frameVersion(), publishedFrame,
                "the result echoes the actuator frame version it was produced from");
        check.equal(trace.phaseOf(tick, "PHYSICS_RESULT_ACCEPTED"), Phase.P1_INGEST_PHYSICS_RESULTS,
                "physics results are ingested in P1, before any solver reads kinematics");
        check.that(sim.physics.droppedResultFrames(1L) >= 2,
                "a bounded result ring drops superseded frames instead of growing");

        // Frame-version monotonicity is enforced by the bridge. Exercise the rule
        // itself, in the phase where publication is legal, rather than tripping
        // the phase guard and calling that evidence.
        Map<Phase, Runnable> stalePublish = new EnumMap<>(Phase.class);
        stalePublish.put(Phase.P10_PERSIST_AND_PUBLISH, () -> check.violates(
                () -> sim.physics.publishCommandFrame(sim.engine, new PhysicsBridge.ActuatorFrame(
                        1L, sim.lifecycle.epoch(1L), 1L, sim.engine.tick(), 1L, List.of(0.0, 0.0, 0.0))),
                "must increase monotonically",
                "an actuator frame version that does not increase is refused by the bridge"));
        sim.tick(null, stalePublish);

        Map<Phase, Runnable> nonFinite = new EnumMap<>(Phase.class);
        nonFinite.put(Phase.P10_PERSIST_AND_PUBLISH, () -> check.violates(
                () -> sim.physics.publishCommandFrame(sim.engine, new PhysicsBridge.ActuatorFrame(
                        1L, sim.lifecycle.epoch(1L), 9_000_000L, sim.engine.tick(), 1L,
                        List.of(Double.NaN, 0.0, 0.0))),
                "non-finite force",
                "the game thread may never hand the backend a force it cannot integrate"));
        sim.tick(null, nonFinite);

        // A backend that restarts its tick index after a reload must not starve.
        sim.unload(1L);
        sim.tick();
        sim.tick();
        sim.loadedShips.add(1L);
        activate(sim, 1L);
        for (int step = 1; step <= 2; step++) {
            sim.physics.physicsStep(1L, step, 1.0, 1.0);
        }
        sim.tick();
        check.that(!sim.lastIngest.accepted().isEmpty(),
                "after a reload the watermark restarts with the new incarnation, so a backend that "
                        + "resets its tick index does not starve the ship for the rest of the session");

        return new Result("flight",
                "Issue #2 required walkthrough: flight against the tick phases",
                check.passed(), trace.render());
    }

    private static Result weaponHit() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 30L, 50L, 50L);
        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "tactical", Set.of("shieldFore", "thrust", "hullFore")));
        activate(sim, 1L);
        long hullVersionBefore = sim.state.version("hull:1");

        sim.queueHit(new Sim.Hit("h-a", 1L, "fore", 30L));
        sim.queueHit(new Sim.Hit("h-b", 1L, "fore", 40L));
        sim.queueHit(new Sim.Hit("h-c", 1L, "fore", 60L));
        sim.tick();
        long damageTick = sim.engine.tick();
        Trace trace = sim.engine.trace();

        check.equal(trace.phaseOf(damageTick, "hit=h-a"), Phase.P7_RESOLVE_INTERACTIONS,
                "interactions resolve in P7");
        check.that(trace.indexOfInTick(damageTick, "hit=h-a") < trace.indexOfInTick(damageTick, "hit=h-b"),
                "hits resolve in a documented deterministic order, not in map order");
        check.that(trace.indexOfInTick(damageTick, "hit=h-b ship=1 region=fore absorbed=20 leak=20") >= 0,
                "the second hit sees the running intra-phase shield state, not the pre-tick value");
        check.equal(sim.lastCommittedPlans.size(), 3, "each hit commits as one atomic plan");
        check.equal(sim.state.read(sim.engine, "ship:1", "shieldFore", -1L), 0L,
                "the fore shield is committed at zero");
        check.equal(sim.state.read(sim.engine, "hull:1", "hullFore", -1L), 0L,
                "the fore hull is committed at zero");
        check.equal(sim.state.read(sim.engine, "hull:1", "thrustersOnline", -1L), 3L,
                "a destroyed hull face takes a thruster with it");

        check.equal(trace.phaseOf(damageTick, "cause=weapon-hit/h-c"), Phase.P8_COMMIT,
                "causal journal entries are appended in P8");
        List<CausalJournal.Entry> chain = sim.journal.entriesForShip(1L);
        CausalJournal.Entry penetration = chain.stream()
                .filter(entry -> entry.causeKind().equals("penetration"))
                .reduce((first, second) -> second)
                .orElseThrow(() -> new SpecViolation("no penetration entry was journalled"));
        List<CausalJournal.Entry> explanation = sim.journal.explain(1L, penetration.sequence());
        check.equal(explanation.size(), 2, "the cause chain walks from the effect back to its origin");
        check.equal(explanation.get(explanation.size() - 1).causeKind(), "weapon-hit",
                "the chain terminates at the originating weapon hit, not at the symptom");
        check.that(penetration.consumers().contains(CausalJournal.Consumer.ALERT)
                        && penetration.consumers().contains(CausalJournal.Consumer.TASK)
                        && penetration.consumers().contains(CausalJournal.Consumer.PRESENTATION),
                "the entry names its presentation, task, and alert consumers");
        check.equal(penetration.versionsAfter().size(), 1,
                "the entry records only the aggregate the change actually moved, not a copy of the world");
        check.that(sim.state.version("hull:1") > hullVersionBefore,
                "the authoritative hull version captured before damage increases after damage");
        List<CausalJournal.Entry> roots = chain.stream()
                .filter(entry -> entry.causeKind().equals("weapon-hit")).toList();
        check.equal(roots.stream().map(entry -> entry.versionsAfter().get("ship:1")).distinct().count(), 3L,
                "each hit records its own version transition instead of fabricating every pair from "
                        + "the final version");

        check.equal(trace.phaseOf(damageTick, "class=CAUSAL_EVENT"), Phase.P9_DERIVE_REPLICATION,
                "presentation is derived in P9 of the same tick as the commit");
        check.that(sim.lastPayloads.stream().anyMatch(payload ->
                        payload.streamClass() == ReplicationBuilder.StreamClass.CAUSAL_EVENT
                                && payload.journalSequences().size() >= 2),
                "the causal payload references committed journal entries rather than inventing an effect");
        check.that(sim.lastPayloads.stream().anyMatch(payload -> payload.fields().containsKey("hullFore")),
                "an entitled structural field really reaches the observer, not only system fields");
        check.that(trace.indexOfInTick(damageTick, "cause=penetration")
                        < trace.indexOfInTick(damageTick, "class=CAUSAL_EVENT"),
                "no presentation event can precede the committed outcome it reports");

        check.equal(trace.phaseOf(damageTick, "TOPOLOGY_DIRTY"), Phase.P8_COMMIT,
                "combat damage invalidates topology in P8, after P4 has already run");
        check.equal(trace.countInTick(damageTick, "TOPOLOGY_JOB_ENQUEUED"), 0L,
                "so no rebuild can be scheduled in the damage tick itself");

        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        sim.commands.submit(throttle(sim, 900L, incarnation, 1L, 1L, 2L));
        sim.tick();
        long nextTick = sim.engine.tick();
        check.equal(trace.phaseOf(nextTick, "TOPOLOGY_JOB_ENQUEUED"), Phase.P4_PUBLISH_TOPOLOGY,
                "the rebuild is scheduled in P4 of the next tick");
        check.equal(sim.state.read(sim.engine, "ship:1", "thrust", -1L), 6L,
                "the next tick's propulsion solve produces throttle 2 times three surviving thrusters, "
                        + "not the eight an undamaged ship would have made");
        CausalJournal.Entry commandEntry = sim.journal.entriesForShip(1L).stream()
                .filter(entry -> entry.causeKind().equals("command")).reduce((first, second) -> second)
                .orElseThrow(() -> new SpecViolation("no command entry was journalled"));
        check.equal(commandEntry.versionsAfter().get("ship:1"),
                commandEntry.versionsBefore().get("ship:1") + 1L,
                "a command journal entry carries the exact version increment caused by its handler");
        check.that(commandEntry.versionsAfter().get("ship:1") < sim.state.version("ship:1"),
                "the command entry does not claim the later propulsion solve as part of the command");

        return new Result("weapon-hit",
                "Issue #2 required walkthrough: weapon hit against the tick phases",
                check.passed(), trace.render());
    }

    private static Result topologyChange() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        sim.declareShip(2L, 100L, 50L, 50L);
        activate(sim, 1L);
        activate(sim, 2L);

        sim.topologyJobSteps = 2;
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "conduitsOnline", 7L, "conduit-a:ship1",
                "player removed a conduit block"));
        sim.tick();
        long editTick = sim.engine.tick();
        Trace trace = sim.engine.trace();

        check.equal(trace.phaseOf(editTick, "hull:1.conduitsOnline=7"), Phase.P2_APPLY_STRUCTURE_EVENTS,
                "authored block changes are applied in P2");
        check.equal(trace.phaseOf(editTick, "TOPOLOGY_DIRTY"), Phase.P2_APPLY_STRUCTURE_EVENTS,
                "the invalidation accompanies the structural change");
        check.equal(trace.phaseOf(editTick, "TOPOLOGY_JOB_ENQUEUED"), Phase.P4_PUBLISH_TOPOLOGY,
                "a P2 edit is scheduled for rebuild in P4 of the same tick");

        long publishedBeforeUnrelatedEdits = sim.jobs.published();
        long supersededBeforeUnrelatedEdits =
                sim.jobs.rejections(TopologyJobs.RejectReason.REGION_SUPERSEDED);
        sim.jobs.advanceWorkers();
        for (int edit = 0; edit < 3; edit++) {
            sim.queueStructureEvent(new Sim.StructureEvent(2L, "conduitsOnline", 7L - edit,
                    "conduit-a:ship2", "unrelated damage on another ship " + edit));
        }
        sim.tick();
        sim.jobs.advanceWorkers();
        sim.tick();

        check.equal(sim.jobs.published() - publishedBeforeUnrelatedEdits, 1L,
                "a rebuild for one ship publishes even though another ship was edited meanwhile: "
                        + "topology staleness is keyed per region, not by one global counter");
        check.equal(sim.jobs.rejections(TopologyJobs.RejectReason.REGION_SUPERSEDED)
                        - supersededBeforeUnrelatedEdits, 0L,
                "an unrelated region's edit supersedes nothing");

        sim.topologyJobSteps = 1;
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "conduitsOnline", 6L, "conduit-a:ship1", "second"));
        sim.tick();
        sim.jobs.advanceWorkers();
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "conduitsOnline", 5L, "conduit-a:ship1", "third"));
        sim.tick();
        long supersededTick = sim.engine.tick();

        check.that(trace.indexOfInTick(supersededTick, "reason=REGION_SUPERSEDED") >= 0,
                "a topology result computed from an older region version is rejected, not applied");
        check.that(trace.indexOfInTick(supersededTick, "obligationReturned=true") >= 0,
                "the rejected region returns to the dirty set instead of being stranded stale");
        check.that(sim.jobs.obligationsReturned() >= 1,
                "returned obligations are counted for the #3 backpressure budget");
        check.that(sim.jobs.inFlightSetConsistent(),
                "no region is marked in flight once nothing is pending, running, or completed");
        check.that(trace.entries().stream().noneMatch(entry -> entry.kind().equals("STRUCTURAL_MUTATION")
                        && entry.phase() != Phase.P2_APPLY_STRUCTURE_EVENTS
                        && entry.phase() != Phase.P8_COMMIT),
                "structure never changes outside P2 and P8, so P3 to P7 always see one frozen view");

        return new Result("topology-change",
                "Issue #2 required walkthrough: topology change against the tick phases",
                check.passed(), trace.render());
    }

    private static Result saveRestart() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "hullFore", 80L, "hull:ship1", "wear"));
        sim.tick();

        long structuralVersion = sim.state.version("hull:1");
        Trace trace = sim.engine.trace();

        sim.engine.setQuiescing(true);
        sim.physics.physicsStep(1L, 99L, 1.0, 1.0);
        sim.tick();
        long quiesceTick = sim.engine.tick();
        check.equal(trace.countInTick(quiesceTick, "PHYSICS_COMMAND_PUBLISHED"), 0L,
                "no actuator frame is published while the server is quiescing");
        check.that(trace.indexOfInTick(quiesceTick, "reason=SERVER_QUIESCING") >= 0,
                "a physics result that arrives during shutdown is rejected, not applied");

        List<Sim.ShipSnapshot> snapshot = sim.exportSnapshot();
        check.equal(snapshot.size(), 1, "the save exports compact domain state for the loaded ship");
        check.equal(snapshot.get(0).hullVersion(), structuralVersion,
                "the exported record carries the version it was saved at");

        Sim.Config restartConfig = config(8, 16, 8, 16, 64, 128, 16, 2);
        Sim restarted = Sim.restore(restartConfig, snapshot);
        Trace restartTrace = restarted.engine.trace();
        check.equal(restarted.state.version("hull:1"), structuralVersion,
                "the reconstructed server keeps the persisted version rather than restarting at zero");
        check.equal(restarted.state.read(restarted.engine, "hull:1", "hullFore", -1L), 80L,
                "persisted domain state survives a real reconstruction, not a reused object");

        long restartIncarnation = restarted.commands.openSession(900L, 10L,
                CommandPipeline.ActorKind.PLAYER, Set.of(1L)).incarnation();
        restarted.commands.grant(10L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        restarted.commands.claimLease(1L, "helm", 900L, restartIncarnation);
        restarted.commands.submit(throttle(restarted, 900L, restartIncarnation, 1L, 1L, 4L));
        restarted.tick();
        check.equal(restarted.lifecycle.state(1L), LifecycleRegistry.State.DISCOVERED,
                "a rehydrated ship is DISCOVERED until its derived indexes are actually built");
        check.equal(restarted.lastCommands.rejected().get(0).reason(),
                CommandPipeline.Rejection.SHIP_NOT_LOADED,
                "commands against a ship whose indexes are not built yet are refused");
        check.that(restartTrace.count("INDEX_BUILD_STARTED") > 0,
                "the restart schedules a real index build rather than declaring success");

        restarted.tick();
        check.equal(restarted.lifecycle.state(1L), LifecycleRegistry.State.ACTIVE,
                "the ship becomes ACTIVE only when the index build publishes");

        restarted.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, 999L, 1L, 5L, 1L, 2.0, 2.0));
        restarted.tick();
        check.that(restarted.physics.rejections(PhysicsBridge.Rejection.EPOCH_MISMATCH) >= 1,
                "a result frame carrying a foreign epoch is rejected on arrival");

        return new Result("save-restart",
                "Issue #2 required walkthrough: save and reload against the tick phases",
                check.passed(), restartTrace.render());
    }

    private static Result disconnectReconnect() {
        Check check = new Check();
        Sim.Config settings = Sim.Config.standard();
        Sim sim = new Sim(settings);
        sim.declareShip(1L, 100L, 50L, 50L);
        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "engineering", Set.of("thrust")));
        activate(sim, 1L);
        Trace trace = sim.engine.trace();

        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        sim.commands.submit(throttle(sim, 900L, incarnation, 1L, 1L, 4L));
        sim.tick();
        check.that(sim.replication.queued(100L) > 0, "a subscribed observer receives bounded deltas");
        for (ReplicationBuilder.Payload payload : sim.lastPayloads) {
            check.that(!payload.fields().containsKey("shieldFore"),
                    "an observer entitled only to thrust never receives shield state");
        }
        check.that(sim.state.read(sim.engine, "ship:1", "shieldFore", -1L) > 0,
                "the withheld field does exist in committed state, so the projection really withheld it");

        sim.queueHit(new Sim.Hit("d-a", 1L, "fore", 90L));
        sim.tick();
        int causalQueued = sim.replication.queued(100L, ReplicationBuilder.StreamClass.CAUSAL_EVENT);
        check.that(causalQueued > 0, "the causal event is queued on its own stream");
        for (int index = 0; index < 4; index++) {
            sim.commands.submit(throttle(sim, 900L, incarnation, 10L + index, 1L, (long) (index + 1)));
            sim.tick();
        }
        check.equal(sim.replication.queued(100L, ReplicationBuilder.StreamClass.CAUSAL_EVENT), causalQueued,
                "four ticks of durable state deltas do not displace the queued causal event, because "
                        + "each stream class has its own bounded queue and its own policy");
        check.that(sim.replication.queued(100L, ReplicationBuilder.StreamClass.DURABLE_DELTA)
                        <= settings.outboundCapacity(),
                "while the durable stream coalesces within its own bound");

        sim.replication.disconnect(sim.engine, 100L);
        sim.commands.closeSession(900L);
        check.that(!sim.replication.isSubscribed(100L), "the observer is no longer subscribed");
        check.equal(sim.replication.queued(100L), 0, "the outbound queues are released on disconnect");
        check.that(sim.commands.leaseHolder(1L, "helm") == null,
                "closing a session revokes its station lease, so a dead connection cannot keep "
                        + "holding the helm against every live client");

        long deadRefusals = sim.commands.rejections(CommandPipeline.Rejection.NOT_AUTHENTICATED);
        check.that(!sim.commands.submit(throttle(sim, 900L, incarnation, 50L, 1L, 4L)),
                "a command from a dead session is refused at submission, before anything is allocated "
                        + "or queued under its claimed identity");
        sim.tick();
        check.equal(sim.lastCommands.accepted().size(), 0,
                "and nothing from the dead session reaches validation");

        long fresh = sim.commands.openSession(900L, 10L, CommandPipeline.ActorKind.PLAYER, Set.of(1L))
                .incarnation();
        check.that(fresh > incarnation, "reconnecting mints a new session incarnation");
        sim.commands.claimLease(1L, "helm", 900L, fresh);
        check.that(!sim.commands.submit(throttle(sim, 900L, incarnation, 60L, 1L, 4L)),
                "an envelope carrying a superseded incarnation is refused at submission");
        check.that(sim.commands.rejections(CommandPipeline.Rejection.NOT_AUTHENTICATED) > deadRefusals,
                "and each such refusal is counted as NOT_AUTHENTICATED");
        sim.tick();

        // A reconnecting client restarts its sequence numbering at 1. Revision 3
        // cleared the replay window when a session was superseded but not when it
        // was closed, so a clean disconnect left the old high-water mark and every
        // subsequent command looked like a replay.
        sim.commands.submit(throttle(sim, 900L, fresh, 1L, 1L, 2L));
        sim.tick();
        check.equal(sim.lastCommands.accepted().size(), 1,
                "a client that reconnects and restarts its sequence at 1 is accepted, because closing "
                        + "a session forgets its replay window along with everything else");

        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "engineering", Set.of("thrust")));
        sim.replication.beginSnapshot(sim.engine, 100L);
        for (int index = 0; index < 3; index++) {
            sim.commands.submit(throttle(sim, 900L, fresh, 100L + index, 1L, (long) (index + 1)));
            sim.tick();
        }
        long snapshotTick = sim.engine.tick();
        check.equal(trace.phaseOf(snapshotTick, "REPLICATION_BUFFERED"), Phase.P9_DERIVE_REPLICATION,
                "deltas produced during the baseline transfer are buffered, not dropped");
        check.that(sim.replication.bufferedForResync(100L) > 0, "the resync buffer holds them");
        check.that(sim.replication.bufferedForResync(100L) <= settings.resyncBufferCapacity(),
                "the resync buffer is bounded, so a client that never finishes cannot grow it forever");

        int replayed = sim.replication.completeSnapshot(sim.engine, 100L);
        check.that(replayed > 0 && replayed <= settings.replayBudgetPerTick(),
                "buffered deltas replay within a per-tick budget rather than all at once");

        sim.replication.beginSnapshot(sim.engine, 100L);
        for (int index = 0; index < settings.resyncBufferCapacity() + 3; index++) {
            sim.commands.submit(throttle(sim, 900L, fresh, 200L + index, 1L, (long) (index % 5 + 1)));
            sim.tick();
        }
        check.that(sim.replication.resyncRestarts() >= 1,
                "an overflowing baseline transfer is abandoned and restarted instead of buffering forever");
        check.that(sim.replication.resyncRequired(100L),
                "the observer is flagged for a fresh resync rather than left silently stale");

        // An observer must stay in the replaying state until its buffer drains.
        // Revision 4 marked it live on the first completeSnapshot call, so a
        // fresh delta was enqueued directly and an older buffered delta then
        // coalesced over it — the client's last delta was a rewind.
        Sim replaying = new Sim(new Sim.Config(8, 16, 64, 128, 64, 32, 32, 16, 8, 8, 1, 8, 16,
                16, 16, 16, 16, 192, 8, 8, 20, 1, 6, 64));
        replaying.declareShip(1L, 100L, 50L, 50L);
        activate(replaying, 1L);
        replaying.replication.subscribe(replaying.engine, new ReplicationBuilder.Observer(
                200L, 1L, "helm", Set.of("throttle")));
        long replayHelm = openHelm(replaying, 700L, 70L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        replaying.replication.beginSnapshot(replaying.engine, 200L);
        replaying.commands.submit(throttle(replaying, 700L, replayHelm, 1L, 1L, 1L));
        replaying.tick();
        replaying.commands.submit(throttle(replaying, 700L, replayHelm, 2L, 1L, 2L));
        replaying.tick();
        replaying.replication.completeSnapshot(replaying.engine, 200L);
        check.that(!replaying.replication.snapshotComplete(200L),
                "with more buffered deltas than the replay budget the baseline is not yet complete");
        replaying.commands.submit(throttle(replaying, 700L, replayHelm, 3L, 1L, 3L));
        replaying.tick();
        for (int guard = 0; guard < 8 && !replaying.replication.snapshotComplete(200L); guard++) {
            replaying.replication.completeSnapshot(replaying.engine, 200L);
        }
        List<ReplicationBuilder.Payload> durable = replaying.replication.queuedFor(200L,
                ReplicationBuilder.StreamClass.DURABLE_DELTA);
        check.that(!durable.isEmpty()
                        && durable.get(durable.size() - 1).fields().getOrDefault("throttle", -1L) == 3L,
                "the last queued durable delta carries the newest committed value: a delta derived "
                        + "during replay buffers behind the replayed ones, so an older buffered delta "
                        + "can never overwrite a newer one");

        return new Result("disconnect-reconnect",
                "Issue #2 required walkthrough: disconnect and reconnect against the tick phases",
                check.passed(), trace.render());
    }

    // ------------------------------------------------------------------
    // Race analysis
    // ------------------------------------------------------------------

    private static Result raceLifecycleDuringTick() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);
        long liveEpoch = sim.lifecycle.epoch(1L);
        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK);

        sim.physics.physicsStep(1L, 1L, 1.0, 1.0);
        sim.commands.submit(throttle(sim, 900L, incarnation, 1L, 1L, 7L));
        sim.commands.submit(new CommandPipeline.Envelope(900L, incarnation, 2L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "helm", 0L, Map.of()));
        sim.unload(1L);

        long throttleBefore = sim.state.read(sim.engine, "ship:1", "throttle", -1L);
        sim.tick();
        long tick = sim.engine.tick();
        Trace trace = sim.engine.trace();

        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.QUIESCING,
                "the disappearance is detected in P0, before anything else in the tick reads lifecycle");
        check.equal(trace.phaseOf(tick, "LIFECYCLE_FENCE"), Phase.P0_RECONCILE_LIFECYCLE,
                "leaving ACTIVE runs the lifecycle fence as one operation, in P0");
        check.equal(sim.lastIngest.accepted().size(), 0,
                "the queued physics result is discarded by the fence rather than applied to a ship "
                        + "that has already gone");
        check.equal(sim.lastCommands.accepted().size(), 0,
                "the queued commands are evicted by the fence rather than validated against stale lifecycle");
        check.equal(sim.acksForLastTick().size(), 2,
                "both evicted envelopes are acknowledged: an action command is not silently dropped "
                        + "just because its queue does not coalesce");
        check.that(sim.acksForLastTick().stream()
                        .allMatch(ack -> ack.outcome().equals("REJECTED:LIFECYCLE_INVALIDATED")),
                "and each is acknowledged with the reason that actually applies, not SUPERSEDED");
        check.equal(sim.state.read(sim.engine, "ship:1", "throttle", -1L), throttleBefore,
                "no state moved for the departed ship");
        check.that(!sim.physics.hasCommandSlot(1L),
                "the physics command slot is cleared so the physics thread receives no further work");
        check.that(sim.lifecycle.epoch(1L) > liveEpoch, "leaving ACTIVE bumps the epoch");
        check.that(sim.awaitingPersistence(1L),
                "the ship holds QUIESCING ownership of its final snapshot until persistence acknowledges");

        sim.tick();
        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.SUSPENDED,
                "ownership is released to SUSPENDED only after the write is acknowledged");
        check.that(sim.engine.trace().count("JOURNAL_RELEASED") > 0,
                "the ship's journal is released once its write is durable");

        sim.loadedShips.add(1L);
        activate(sim, 1L);
        sim.failNextPersistence = true;
        sim.unload(1L);
        sim.tick();
        sim.tick();
        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.MISSING,
                "a failed final write quarantines the ship as MISSING instead of losing it quietly");

        // A quarantined ship whose structure reappears and whose state is still
        // held recovers, rather than staying quarantined forever.
        int aggregatesBefore = sim.state.aggregateCount();
        sim.loadedShips.add(1L);
        activate(sim, 1L);
        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.ACTIVE,
                "MISSING to DISCOVERED is actually taken when the structure reappears with state to "
                        + "rehydrate from, so a quarantined ship is not quarantined forever");
        check.equal(sim.state.aggregateCount(), aggregatesBefore,
                "and its state was never released out from under it while it was still loaded");

        // The other half: a ship whose record and state are both gone must not be
        // resurrected into a solver. Revision 3 retired a ship that was still
        // loaded, released its aggregates, rediscovered it, and threw in P5.
        Sim orphan = Sim.standard();
        orphan.declareShip(9L, 100L, 50L, 50L);
        activate(orphan, 9L);
        orphan.unload(9L);
        for (int index = 0; index < 50; index++) {
            orphan.tick();
        }
        check.that(orphan.lifecycle.shipsRetired() > 0, "the unloaded ship is eventually retired");
        orphan.loadedShips.add(9L);
        for (int index = 0; index < 4; index++) {
            orphan.tick();
        }
        check.equal(orphan.lifecycle.state(9L), LifecycleRegistry.State.MISSING,
                "a ship whose structure reappears with nothing to rehydrate from is quarantined as "
                        + "MISSING rather than handed to a solver with no state");
        check.that(orphan.engine.trace().count("RETIREMENT_HELD") > 0,
                "and retirement is held while it is still in the loaded set, so its state cannot be "
                        + "released a second time underneath it");

        return new Result("race-lifecycle-during-tick",
                "Issue #2 required experiment: race analysis for a lifecycle change between ticks",
                check.passed(), trace.render());
    }

    private static Result raceUnloadDuringPhysics() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);
        long liveEpoch = sim.lifecycle.epoch(1L);

        // The attack that revision 2 missed: poison the watermark with the very
        // first frame of an incarnation, before any well-formed frame exists.
        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, liveEpoch, 1L, 1L << 40, 1L,
                1.0, 1.0));
        sim.tick();
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.IMPLAUSIBLE_TICK_INDEX) >= 1,
                "the exact plausibility ceiling is refused as the first frame of a fresh incarnation, "
                        + "when no prior watermark can provide a second rejection path");
        sim.physics.physicsStep(1L, 1L, 1.0, 1.0);
        sim.tick();
        check.equal(sim.lastIngest.accepted().size(), 1,
                "and the ship still receives kinematics afterwards, so the attack is not a denial of service");

        long liveGeneration = sim.actuatorGenerations.getOrDefault(1L, 1L);
        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L), 8L, 2L,
                liveGeneration - 1L, 1.0, 1.0));
        sim.tick();
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.ACTUATOR_GENERATION_STALE) >= 1,
                "a frame produced from a superseded actuator set is refused");

        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L), 9L, 3L,
                liveGeneration, Double.NaN, 0.0));
        sim.tick();
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.NON_FINITE_VALUE) >= 1,
                "a frame carrying a non-finite value is refused rather than trusted");

        // A re-delivered frame must NOT reset the watermark: revision 3's reset
        // fired on any run of rejections, so nine copies of one old frame wiped a
        // healthy watermark and the ninth copy was then accepted, rewinding
        // kinematics.
        long resetsBefore = sim.physics.watermarkResets();
        double positionBefore = sim.lastIngest.accepted().isEmpty() ? 0.0
                : sim.lastIngest.accepted().get(0).positionX();
        for (int index = 0; index < 12; index++) {
            sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L),
                    20L + index, 1L, liveGeneration, -999.0, 0.0));
            sim.tick();
        }
        check.equal(sim.physics.watermarkResets(), resetsBefore,
                "a repeatedly re-delivered frame is re-delivery, not a renumbered backend, so it does "
                        + "not reset the watermark");
        check.that(sim.lastIngest.accepted().isEmpty()
                        || sim.lastIngest.accepted().get(0).positionX() != -999.0,
                "and the replayed frame is never accepted, so kinematics cannot be rewound by "
                        + "repetition alone");

        // A genuinely renumbered backend produces an increasing run below a high
        // watermark, and that does reset it — the case the self-heal exists for.
        sim.physics.physicsStep(1L, 500L, 500.0, 1.0);
        sim.tick();
        check.equal(sim.lastIngest.accepted().get(0).physTickIndex(), 500L,
                "the watermark is high before the renumbering test, so the run below it is genuinely "
                        + "out of order rather than trivially accepted");
        long resetsAtHighWatermark = sim.physics.watermarkResets();
        for (int index = 0; index < 8; index++) {
            sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L),
                    30L + index, index % 2L + 1L, liveGeneration, -500.0, 0.0));
            sim.tick();
        }
        check.equal(sim.physics.watermarkResets(), resetsAtHighWatermark,
                "alternating stale indices never constitute a strictly increasing rejected run");
        long staleRejections = sim.physics.rejections(PhysicsBridge.Rejection.OUT_OF_ORDER);
        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L),
                39L, 1L, liveGeneration, -501.0, 0.0));
        sim.tick();
        check.equal(sim.lastIngest.accepted().size(), 0,
                "a stale frame remains rejected after the alternating replay sequence");
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.OUT_OF_ORDER) > staleRejections,
                "the post-alternation stale frame is recorded as OUT_OF_ORDER");
        sim.physics.physicsStep(1L, 501L, 501.0, 1.0);
        sim.tick();
        check.equal(sim.lastIngest.accepted().get(0).physTickIndex(), 501L,
                "a genuinely newer frame clears the abandoned alternating streak");
        for (int index = 100; index <= 107; index++) {
            sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L),
                    40L + index, index, liveGeneration, 2.0, 2.0));
            sim.tick();
        }
        check.that(sim.physics.watermarkResets() > resetsAtHighWatermark,
                "an increasing run of out-of-order frames is a renumbered backend and does reset the "
                        + "watermark, so the ship is not starved for the rest of the session");
        long rejectedAfterClamp = sim.physics.rejections(PhysicsBridge.Rejection.OUT_OF_ORDER);
        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L),
                60L, 1L, liveGeneration, -1.0, 0.0));
        sim.tick();
        check.equal(sim.lastIngest.accepted().size(), 0,
                "resetting the watermark clamps it to 99, so stale index 1 remains rejected");
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.OUT_OF_ORDER) > rejectedAfterClamp,
                "the post-reset stale frame is counted as OUT_OF_ORDER");
        sim.physics.physicsStep(1L, 108L, 108.0, 3.0);
        sim.tick();
        check.equal(sim.lastIngest.accepted().get(0).physTickIndex(), 108L,
                "index 108 is accepted after the bounded reset, proving recovery without rewind");

        // The ceiling is inclusive: a frame at exactly the maximum is refused, so
        // one poisoned frame cannot claim the slot a reset opens.
        long implausibleBefore = sim.physics.rejections(PhysicsBridge.Rejection.IMPLAUSIBLE_TICK_INDEX);
        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, sim.lifecycle.epoch(1L), 60L,
                1L << 40, liveGeneration, 1.0, 1.0));
        sim.tick();
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.IMPLAUSIBLE_TICK_INDEX)
                        > implausibleBefore,
                "a frame at exactly the plausibility ceiling is refused, not admitted by an off-by-one");

        long hullVersionBefore = sim.state.version("hull:1");
        sim.unload(1L);
        sim.tick();
        sim.tick();
        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.SUSPENDED, "the ship is suspended");

        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, liveEpoch, 7L, 700L, 1L, 5.0, 5.0));
        sim.tick();
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.SHIP_NOT_ACTIVE) >= 1,
                "a physics result for a suspended ship is rejected");

        sim.loadedShips.add(1L);
        activate(sim, 1L);
        sim.physics.injectLateResult(new PhysicsBridge.ResultFrame(1L, liveEpoch, 7L, 701L, 1L, 5.0, 5.0));
        sim.tick();
        check.that(sim.physics.rejections(PhysicsBridge.Rejection.EPOCH_MISMATCH) >= 1,
                "a physics result from the pre-unload epoch is rejected after reactivation");
        check.equal(sim.state.version("hull:1"), hullVersionBefore,
                "no rejected physics result mutated structural state");

        return new Result("race-unload-during-physics",
                "Issue #2 required experiment: race analysis for unload during physics",
                check.passed(), sim.engine.trace().render());
    }

    private static Result raceUnloadDuringTopologyJob() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);

        sim.topologyJobSteps = 3;
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "conduitsOnline", 7L, "conduit-a:ship1", "edit"));
        sim.tick();
        check.that(sim.jobs.pendingCount() + sim.jobs.runningCount() >= 1, "a rebuild job is in flight");

        sim.jobs.advanceWorkers();
        sim.unload(1L);
        sim.tick();
        Trace trace = sim.engine.trace();
        check.that(trace.count("TOPOLOGY_JOBS_CANCELLED") > 0,
                "the lifecycle fence cancels the ship's in-flight topology jobs cooperatively");
        sim.jobs.advanceWorkers();
        sim.tick();

        check.equal(sim.jobs.rejections(TopologyJobs.RejectReason.CANCELLED), 1L,
                "the cooperatively cancelled job is rejected for exactly CANCELLED");
        check.equal(sim.jobs.published(), 0L, "nothing was published for the unloaded ship");
        check.that(sim.jobs.inFlightSetConsistent(),
                "the in-flight region set is empty once no job is pending, running, or completed");

        return new Result("race-unload-during-topology-job",
                "Issue #2 required experiment: race analysis for unload during a topology job",
                check.passed(), trace.render());
    }

    private static Result raceSplitAndDimensionChange() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);

        sim.topologyJobSteps = 2;
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "conduitsOnline", 7L, "conduit-a:ship1", "edit"));
        sim.tick();
        long jobEpoch = sim.lifecycle.epoch(1L);
        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);

        Map<Phase, Runnable> startReconcile = new EnumMap<>(Phase.class);
        startReconcile.put(Phase.P0_RECONCILE_LIFECYCLE, () -> sim.lifecycle.transition(
                sim.engine, 1L, LifecycleRegistry.State.RECONCILING, "connectivity split hint"));
        sim.jobs.advanceWorkers();
        sim.tick(null, startReconcile);
        Trace trace = sim.engine.trace();
        check.equal(sim.lifecycle.state(1L), LifecycleRegistry.State.RECONCILING,
                "a suspected identity change moves the ship to RECONCILING");
        check.that(trace.count("LIFECYCLE_FENCE") > 0,
                "entering RECONCILING runs the same fence as any other departure from ACTIVE");
        check.that(!sim.physics.hasCommandSlot(1L),
                "a reconciling ship receives no further actuator frames");

        check.that(sim.commands.leaseHolder(1L, "helm") == null,
                "the fence releases the station lease, so a reconciling ship has no controller");
        sim.commands.submit(throttle(sim, 900L, incarnation, 1L, 1L, 4L));
        sim.tick();
        check.equal(sim.lastCommands.rejected().get(0).reason(), CommandPipeline.Rejection.LIFECYCLE_BUSY,
                "commands are rejected with LIFECYCLE_BUSY while identity is being reconciled, ahead "
                        + "of any permission or lease check");
        sim.jobs.advanceWorkers();

        // A cross-dimension transfer is a reconciliation with a dimension change.
        Map<Phase, Runnable> finishReconcile = new EnumMap<>(Phase.class);
        finishReconcile.put(Phase.P0_RECONCILE_LIFECYCLE, () -> {
            sim.lifecycle.changeDimension(sim.engine, 1L, "orbit");
            sim.lifecycle.transition(sim.engine, 1L, LifecycleRegistry.State.ACTIVE,
                    "reconciliation complete");
        });
        finishReconcile.put(Phase.P8_COMMIT, () -> sim.lifecycle.markOrphaned(sim.engine, 1L, 2));
        sim.tick(null, finishReconcile);

        check.equal(sim.lifecycle.dimension(1L), "orbit",
                "a cross-dimension transfer records the new dimension on the ship's identity");
        check.that(sim.lifecycle.epoch(1L) > jobEpoch + 1,
                "the dimension change bumps the epoch on top of the reconciliation bump");
        check.equal(sim.jobs.rejections(TopologyJobs.RejectReason.CANCELLED), 1L,
                "the pre-split job is rejected for exactly CANCELLED after the fence marks it");
        check.equal(sim.jobs.published(), 0L, "no stale topology is published across a split");
        check.equal(sim.lifecycle.orphanedComponents(1L), 2,
                "components with no successor are retained as orphaned rather than silently deleted");

        Sim stuck = Sim.standard();
        stuck.declareShip(5L, 100L, 50L, 50L);
        activate(stuck, 5L);
        Map<Phase, Runnable> stall = new EnumMap<>(Phase.class);
        stall.put(Phase.P0_RECONCILE_LIFECYCLE, () -> stuck.lifecycle.transition(
                stuck.engine, 5L, LifecycleRegistry.State.RECONCILING, "hint that never resolves"));
        stuck.tick(null, stall);
        for (int index = 0; index < 6; index++) {
            stuck.tick();
        }
        check.that(stuck.engine.trace().count("reconciliation deadline expired") > 0,
                "a reconciliation that misses its deadline quarantines the ship instead of hanging");
        check.equal(stuck.lifecycle.state(5L), LifecycleRegistry.State.ACTIVE,
                "and because its structure is still loaded and its state is still held, the next "
                        + "reconciliation recovers it rather than leaving it quarantined forever");

        return new Result("race-split-and-dimension-change",
                "Issue #2 required experiment: race analysis for split, reconciliation deadline, and "
                        + "cross-dimension transfer",
                check.passed(), trace.render());
    }

    // ------------------------------------------------------------------
    // Journal retention
    // ------------------------------------------------------------------

    private static Result journalRetention() {
        Check check = new Check();
        Sim sim = new Sim(config(8, 16, 3, 4, 32, 64, 16, 1));
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);

        String[][] events = {
            {"reactor-scram", "power", "deck1"},
            {"conduit-severed", "power", "deck2"},
            {"breach", "atmosphere", "deck3"},
            {"fire", "hazard", "deck4"},
            {"emitter-failure", "shields", "deck5"},
        };
        Map<Phase, Runnable> appendAll = new EnumMap<>(Phase.class);
        appendAll.put(Phase.P8_COMMIT, () -> {
            for (String[] event : events) {
                sim.journal.append(sim.engine, 1L, 0L, event[0], event[0] + "-ref", event[1], event[2],
                        Map.of(), Map.of(), "recorded", Set.of(CausalJournal.Consumer.DIAGNOSTIC),
                        CausalJournal.Severity.CRITICAL);
            }
        });
        sim.tick(null, appendAll);

        check.equal(sim.journal.retainedCount(1L), 3, "the detail ring stays inside its per-ship capacity");
        check.equal(sim.journal.droppedFacts(), 0L,
                "no fact is destroyed: eviction with a differently keyed neighbour still aggregates");
        check.that(sim.journal.aggregatedFacts() >= 2,
                "evicted detail becomes an aggregate rather than disappearing");
        List<CausalJournal.Aggregate> aggregates = sim.journal.aggregatesForShip(1L);
        check.that(aggregates.stream().anyMatch(a -> a.causeKind().equals("reactor-scram")),
                "the root cause survives eviction as an aggregate, which is what makes a cascade "
                        + "explainable after the detail has aged out");

        // More distinct keys than the aggregate table can hold: the fact must
        // still survive as a count, not be dropped.
        Map<Phase, Runnable> manyKeys = new EnumMap<>(Phase.class);
        manyKeys.put(Phase.P8_COMMIT, () -> {
            for (int index = 0; index < 24; index++) {
                sim.journal.append(sim.engine, 1L, 0L, "kind" + index, "ref", "system" + index,
                        "region" + index, Map.of(), Map.of(), "x",
                        Set.of(CausalJournal.Consumer.DIAGNOSTIC), CausalJournal.Severity.INFO);
            }
        });
        sim.tick(null, manyKeys);
        check.equal(sim.journal.droppedFacts(), 0L,
                "when the aggregate table is full the weakest entry folds into a residual bucket "
                        + "instead of the new fact being thrown away");
        check.that(sim.journal.residualFolds() > 0, "and the fold is counted");
        check.that(sim.journal.aggregatesForShip(1L).stream()
                        .anyMatch(a -> a.causeKind().equals("other") && a.count() > 1),
                "the residual bucket keeps the count of everything folded into it");
        check.that(sim.journal.totalAggregates() <= sim.journal.globalAggregateCapacity(),
                "this ship's aggregates stay inside the cap");

        Sim wide = new Sim(config(8, 16, 4, 8, 12, 24, 16, 1));
        for (long shipId = 1; shipId <= 6; shipId++) {
            wide.declareShip(shipId, 100L, 50L, 50L);
        }
        for (long shipId = 1; shipId <= 6; shipId++) {
            activate(wide, shipId);
        }
        Map<Phase, Runnable> flood = new EnumMap<>(Phase.class);
        flood.put(Phase.P8_COMMIT, () -> {
            for (long shipId = 1; shipId <= 6; shipId++) {
                for (int index = 0; index < 4; index++) {
                    wide.journal.append(wide.engine, shipId, 0L, "hit", "h" + index, "shields", "fore",
                            Map.of(), Map.of(), "x", Set.of(CausalJournal.Consumer.DIAGNOSTIC),
                            CausalJournal.Severity.INFO);
                }
            }
        });
        wide.tick(null, flood);
        check.that(wide.journal.retainedDetail() <= wide.journal.globalDetailCapacity(),
                "retained detail stays inside the global cap across every ship");
        check.equal(wide.journal.droppedFacts(), 0L, "the global cap aggregates rather than destroys");
        check.that(wide.journal.totalAggregates() <= wide.journal.globalAggregateCapacity(),
                "and the aggregate cap holds **across** ships, where six ships times a per-ship table "
                        + "would otherwise exceed it (" + wide.journal.totalAggregates() + " of "
                        + wide.journal.globalAggregateCapacity() + ")");
        check.that(BoundedSweep.exceededBounds(wide).isEmpty(),
                "and the sweep sees it, because it now measures nested totals rather than the outer "
                        + "map alone: " + BoundedSweep.exceededBounds(wide));
        check.equal(BoundedSweep.evaluatedNestedMaximum(wide, "CausalJournal.detail"),
                wide.journal.globalDetailCapacity(),
                "the sweep evaluates journal detail against this simulation's configured global cap, "
                        + "not a hand-picked constant that a smaller configuration would slip under");
        check.equal(BoundedSweep.evaluatedNestedMaximum(wide, "CausalJournal.aggregates"),
                wide.journal.globalAggregateCapacity(),
                "and journal aggregates likewise: where the model enforces a runtime capacity, the "
                        + "sweep measures against that capacity");
        check.equal(BoundedSweep.evaluatedMaximum(wide, "TopologyJobs.running"),
                wide.jobs.maxConcurrentWorkers(),
                "and the topology worker set against the configured concurrency");

        // The per-tick append list may drop diagnostics, but a client-facing
        // entry it drops will never reach P9 and no later delta corrects the
        // omission. Revision 4 dropped it silently; the observer now resyncs.
        Sim burst = new Sim(new Sim.Config(8, 16, 64, 128, 2, 32, 32, 16, 8, 8, 4, 8, 16, 16, 16,
                16, 16, 192, 8, 8, 20, 1, 6, 64));
        burst.declareShip(1L, 100L, 50L, 50L);
        activate(burst, 1L);
        burst.replication.subscribe(burst.engine, new ReplicationBuilder.Observer(
                300L, 1L, "tactical", Set.of("shieldFore")));
        Map<Phase, Runnable> diagnosticOverflow = new EnumMap<>(Phase.class);
        diagnosticOverflow.put(Phase.P8_COMMIT, () -> {
            for (int index = 1; index <= 3; index++) {
                burst.journal.append(burst.engine, 1L, 0L, "metric", "m" + index, "power", "deck1",
                        Map.of(), Map.of(), "x",
                        Set.of(CausalJournal.Consumer.DIAGNOSTIC), CausalJournal.Severity.INFO);
            }
        });
        burst.tick(null, diagnosticOverflow);
        check.that(!burst.replication.resyncRequired(300L),
                "overflowing the per-tick list with diagnostics alone flags nothing: diagnostics are "
                        + "the droppable class");
        Map<Phase, Runnable> presentationOverflow = new EnumMap<>(Phase.class);
        presentationOverflow.put(Phase.P8_COMMIT, () -> {
            for (int index = 1; index <= 3; index++) {
                burst.journal.append(burst.engine, 1L, 0L, "hit", "h" + index, "shields", "fore",
                        Map.of(), Map.of(), "x",
                        Set.of(CausalJournal.Consumer.PRESENTATION), CausalJournal.Severity.CRITICAL);
            }
        });
        burst.tick(null, presentationOverflow);
        check.that(burst.journal.clientFacingTickDrops() > 0,
                "a presentation-consumer entry really was dropped by the per-tick bound");
        check.that(burst.replication.resyncRequired(300L),
                "and the ship's observer is flagged for resync in the same tick, so a causal event "
                        + "lost before P9 cannot leave a client silently believing nothing happened");

        // Global pressure, which the single-ship fixture above can never create:
        // six ships, two aggregate slots each, and a global ceiling of eight.
        // Eviction crosses ship tables, and when no slot can be freed the
        // incoming fact folds into that ship's residual instead of being
        // inserted over the ceiling. Revision 3 inserted regardless of whether
        // eviction succeeded (review F, R3-03); without this fixture that exact
        // regression passes the whole suite, because a per-ship table that
        // always has room hides it.
        Sim tight = new Sim(config(8, 16, 3, 2, 32, 8, 16, 1));
        for (long shipId = 1; shipId <= 6; shipId++) {
            tight.declareShip(shipId, 100L, 50L, 50L);
            activate(tight, shipId);
        }
        Map<Phase, Runnable> globalPressure = new EnumMap<>(Phase.class);
        globalPressure.put(Phase.P8_COMMIT, () -> {
            for (long shipId = 1; shipId <= 6; shipId++) {
                for (int index = 0; index < 8; index++) {
                    tight.journal.append(tight.engine, shipId, 0L, "cause" + index, "ref" + index,
                            "system" + index, "region" + index, Map.of(), Map.of(), "x",
                            Set.of(CausalJournal.Consumer.DIAGNOSTIC), CausalJournal.Severity.INFO);
                }
            }
        });
        for (int round = 0; round < 6; round++) {
            tight.tick(null, globalPressure);
        }

        check.that(tight.journal.totalAggregates() <= tight.journal.globalAggregateCapacity(),
                "the global aggregate ceiling holds under pressure from more ships than it has "
                        + "slots: an aggregate is inserted only once eviction has actually freed a "
                        + "slot, never merely because eviction was attempted");
        check.that(tight.journal.residualFolds() > 0,
                "and the facts that could not hold a slot are folded into a residual rather than "
                        + "silently inserted over the ceiling");
        check.equal(tight.journal.droppedFacts(), 0L,
                "global aggregate pressure never destroys a fact while preserving the numeric cap");

        return new Result("journal-retention",
                "Issue #2 acceptance criterion: causal journal retention budget",
                check.passed(), sim.engine.trace().render());
    }

    // ------------------------------------------------------------------
    // Idle cost
    // ------------------------------------------------------------------

    private static Result idleCost() {
        Check check = new Check();
        Sim sim = Sim.standard();
        for (long shipId = 1; shipId <= 5; shipId++) {
            sim.declareShip(shipId, 100L, 50L, 50L);
        }
        for (long shipId = 1; shipId <= 5; shipId++) {
            activate(sim, shipId);
        }
        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "engineering", Set.of("thrust")));
        sim.tick();

        long skippedBefore = sim.replication.payloadsSkippedAsUnchanged();
        Trace trace = sim.engine.trace();
        long mutationsBefore = trace.count("SYSTEM_MUTATION");

        for (int index = 0; index < 3; index++) {
            sim.tick();
        }
        long idleTick = sim.engine.tick();

        check.equal(trace.countInTick(idleTick, "SYSTEM_MUTATION"), 0L,
                "an idle fleet performs no power or systems solve at all: work scales with changed "
                        + "and active state, not with the number of loaded ships");
        check.equal(trace.count("SYSTEM_MUTATION"), mutationsBefore,
                "no solve ran during any of the quiet ticks");
        check.that(sim.replication.payloadsSkippedAsUnchanged() > skippedBefore,
                "an unchanged observer costs a set lookup rather than a rebuilt payload");
        check.equal(trace.countInTick(idleTick, "class=DURABLE_DELTA"), 0L,
                "an idle server sends no recurring full-state stream");

        for (int index = 0; index < sim.config.solveCadenceTicks() + 1; index++) {
            sim.tick();
        }
        check.that(trace.count("SYSTEM_MUTATION") > mutationsBefore,
                "the bounded cadence refresh re-solves an idle ship eventually rather than never");

        return new Result("idle-cost",
                "Issue #2 performance consideration: work scales with changed and active state",
                check.passed(), trace.render());
    }

    // ------------------------------------------------------------------
    // Retention and release over many lifecycles
    // ------------------------------------------------------------------

    private static Result retentionAndRelease() {
        Check check = new Check();
        Sim sim = Sim.standard();
        Trace trace = sim.engine.trace();

        // Deliberately more cycles and more sessions than any declared maximum,
        // so the sweep is exercised against its own numbers rather than a
        // fraction of them.
        for (long shipId = 1; shipId <= 80; shipId++) {
            sim.declareShip(shipId, 100L, 50L, 50L);
            activate(sim, shipId);
            sim.unload(shipId);
            sim.tick();
            sim.tick();
        }
        for (long sessionId = 1; sessionId <= 200; sessionId++) {
            sim.commands.openSession(sessionId, sessionId, CommandPipeline.ActorKind.PLAYER, Set.of());
            sim.commands.grant(sessionId, CommandPipeline.CommandKind.SET_THROTTLE.name());
            sim.commands.grantSensorContact(sessionId, 1L);
            sim.commands.closeSession(sessionId);
            sim.commands.forgetActor(sessionId);
        }
        for (int index = 0; index < 60; index++) {
            sim.tick();
        }

        check.that(sim.lifecycle.shipsRetired() > 0,
                "a ship dormant beyond the rehydration window is retired rather than kept forever");
        check.that(sim.lifecycle.tombstonesPruned() > 0,
                "and its tombstone is pruned after the retention window, so the lifecycle table does "
                        + "not grow with every ship the server has ever seen");
        check.that(trace.count("STATE_RELEASED") > 0,
                "the retired ship's domain state is released rather than retained forever");
        check.that(trace.count("JOURNAL_RELEASED") > 0, "and so is its journal");
        check.that(trace.count("PHYSICS_RELEASED") > 0, "and so are its physics structures");
        check.that(sim.lifecycle.recordCount() < 80,
                "after 80 load and unload cycles fewer than 80 lifecycle records remain: retention is "
                        + "bounded by the window, not by history (" + sim.lifecycle.recordCount() + ")");
        check.that(sim.state.aggregateCount() < 160,
                "released ships no longer hold aggregates (" + sim.state.aggregateCount() + ")");
        check.that(BoundedSweep.exceededBounds(sim).isEmpty(),
                "every declared collection bound, including nested totals, still holds after 80 ship "
                        + "cycles and 200 sessions: " + BoundedSweep.exceededBounds(sim));

        return new Result("retention-and-release",
                "Issue #2 performance consideration: retention is bounded by a window, not by history",
                check.passed(), trace.render());
    }

    // ------------------------------------------------------------------
    // Abuse resistance
    // ------------------------------------------------------------------

    private static Result abuseResistance() {
        Check check = new Check();
        Sim sim = new Sim(config(8, 16, 8, 16, 64, 128, 8, 1));
        sim.declareShip(1L, 100L, 50L, 50L);
        activate(sim, 1L);
        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK);

        // The amplification a review reproduced: one session superseding its own
        // command thousands of times between ticks must not be able to allocate
        // one record, one journal entry, and one acknowledgement per submission.
        int submitted = 0;
        for (int index = 0; index < 5_000; index++) {
            if (sim.commands.submit(throttle(sim, 900L, incarnation, 100L + index, 1L,
                    (long) (index % 7)))) {
                submitted++;
            }
        }
        check.that(submitted <= 8,
                "the per-session submission limit is applied at submit time, before any work is "
                        + "allocated, rather than during validation (" + submitted + " accepted)");
        check.that(sim.commands.supersededPendingCount() <= sim.config.desiredStateCapacity(),
                "the supersession record is a bounded queue, not a list the client can grow");
        long journalBefore = sim.journal.retainedDetail();
        sim.tick();
        check.that(sim.journal.retainedDetail() <= sim.journal.globalDetailCapacity(),
                "the journal stays inside its global cap under the burst");
        long rejectionsThisTick = sim.lastCommands.rejected().size();
        check.that(rejectionsThisTick > 1, "the burst really did produce several rejections in one tick");
        check.equal(sim.engine.trace().countInTick(sim.engine.tick(), "cause=command-rejections"), 1L,
                "and they produce exactly one summary journal entry, not one entry each — a size bound "
                        + "alone would pass with one entry per rejection, because the ring caps it anyway");
        check.that(sim.acksForLastTick().size() <= sim.config.ackCapacity(),
                "acknowledgements stay inside their bounded queue");
        check.that(BoundedSweep.exceededBounds(sim).isEmpty(),
                "no declared collection bound is exceeded by the burst: "
                        + BoundedSweep.exceededBounds(sim));

        // A thousand forged session ids. Revision 4 allocated a rate-map entry
        // under the claimed id before any identity check ran, so this burst held
        // a thousand entries against a declared maximum of sixty-four — and the
        // post-scenario sweep missed it because P3 clears the window.
        long forgedRefusals = sim.commands.rejections(CommandPipeline.Rejection.NOT_AUTHENTICATED);
        int forgedAccepted = 0;
        for (long forged = 100_000L; forged < 101_000L; forged++) {
            if (sim.commands.submit(new CommandPipeline.Envelope(forged, 1L, 1L,
                    CommandPipeline.CommandKind.SET_THROTTLE, 1L, "helm", 0L,
                    Map.of("throttle", 1L)))) {
                forgedAccepted++;
            }
        }
        check.equal(forgedAccepted, 0,
                "every envelope claiming an unknown session is refused at submission, before anything "
                        + "is allocated under the claimed identity");
        check.that(sim.commands.rejections(CommandPipeline.Rejection.NOT_AUTHENTICATED)
                        - forgedRefusals >= 1_000L,
                "and each forged claim is counted as NOT_AUTHENTICATED");
        check.that(BoundedSweep.exceededBounds(sim).isEmpty(),
                "the sweep is evaluated at the transient allocation point — between the forged burst "
                        + "and the tick that would clear a rate window — and every bound still holds: "
                        + BoundedSweep.exceededBounds(sim));

        // Interleaved action and desired-state commands from two sessions must
        // not manufacture a replay rejection. Revision 4 compared the two queue
        // heads' raw sequence numbers, so another session's high sequence at the
        // desired-state head drained one session's pair backwards and rejected
        // its first command as a replay.
        Sim ordered = new Sim(config(8, 16, 8, 16, 64, 128, 16, 1));
        ordered.declareShip(1L, 100L, 50L, 50L);
        activate(ordered, 1L);
        long orderedIncarnation = openHelm(ordered, 900L, 10L, 1L,
                CommandPipeline.CommandKind.SET_THROTTLE, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK);
        long bystander = ordered.commands.openSession(901L, 11L, CommandPipeline.ActorKind.PLAYER,
                Set.of(1L)).incarnation();
        ordered.commands.grant(11L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        ordered.commands.claimLease(1L, "nav", 901L, bystander);
        ordered.commands.submit(new CommandPipeline.Envelope(901L, bystander, 100L,
                CommandPipeline.CommandKind.SET_THROTTLE, 1L, "nav", 0L, Map.of("throttle", 9L)));
        ordered.commands.submit(throttle(ordered, 900L, orderedIncarnation, 1L, 1L, 4L));
        ordered.commands.submit(new CommandPipeline.Envelope(900L, orderedIncarnation, 2L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "helm", 0L, Map.of()));
        ordered.tick();
        check.equal(ordered.lastCommands.accepted().size(), 3,
                "all three commands from the two sessions are accepted: each session's envelopes drain "
                        + "in its own sequence order, and sequences from different sessions are never "
                        + "compared, so a bystander's high sequence at a queue head cannot make an "
                        + "interleaved pair look like a replay");
        check.equal(ordered.commands.rejections(CommandPipeline.Rejection.REPLAY_OR_SEQUENCE), 0L,
                "and no false replay rejection is recorded");

        // A delayed lower sequence must be refused before coalescing can see it.
        // Revision 4 coalesced first and replay-checked later, so a delayed
        // sequence 2 superseded a queued sequence 3 and rewound the throttle.
        check.that(ordered.commands.submit(throttle(ordered, 900L, orderedIncarnation, 10L, 1L, 7L)),
                "a fresh desired-state command is queued");
        check.that(!ordered.commands.submit(throttle(ordered, 900L, orderedIncarnation, 9L, 1L, 5L)),
                "a delayed lower sequence from the same incarnation is refused at submission, against "
                        + "the highest-received watermark, before coalescing could let it replace the "
                        + "newer queued value");
        ordered.tick();
        check.equal(ordered.state.read(ordered.engine, "ship:1", "throttle", -1L), 7L,
                "the newer value is what commits");
        check.that(ordered.acksForLastTick().stream().anyMatch(
                        ack -> ack.sequence() == 10L && ack.outcome().equals("APPLIED")),
                "and the newer command is acknowledged APPLIED rather than SUPERSEDED by a replay");

        // Control-version freshness is deliberately not modelled or asserted
        // here. The check this block used to carry passed only because the test
        // helper read the control version out of the server — no wire payload
        // ever carried it — which proved nothing about a real client. Stage 8
        // is deferred to Issue #6 with the client contract it depends on.

        return new Result("abuse-resistance",
                "Issue #2 multiplayer consideration: a client cannot amplify server work, and honest "
                        + "clients are not rejected by the rules that stop dishonest ones",
                check.passed(), sim.engine.trace().render());
    }

    // ------------------------------------------------------------------
    // Adversarial review, executed
    // ------------------------------------------------------------------

    private static Result adversarialInvariants() {
        Check check = new Check();
        Sim sim = Sim.standard();
        sim.declareShip(1L, 100L, 50L, 50L);
        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "science", Set.of("thrust")));
        activate(sim, 1L);

        CommandPipeline.assertRequestShaped(CommandPipeline.declaredCommandNames());
        check.violates(() -> CommandPipeline.assertRequestShaped(List.of("APPLY_DAMAGE")),
                "names an outcome", "an outcome-shaped command name is caught by the guard");
        check.violates(() -> CommandPipeline.assertRequestShaped(List.of("SET_HULL_INTEGRITY")),
                "names an outcome", "a differently phrased outcome name is caught too");
        sim.commands.assertHandlerCoverage();
        CommandPipeline bare = new CommandPipeline(4, 4, 4, 4);
        bare.registerHandler(CommandPipeline.CommandKind.SET_THROTTLE, command -> { });
        check.violates(bare::assertHandlerCoverage, "no handler registered",
                "a command kind with no handler fails the specification, because accepting a command "
                        + "the tick cannot apply would make the acknowledgement false");

        check.that(BoundedSweep.undeclaredFields().isEmpty(),
                "every collection field in the model declares a maximum: "
                        + BoundedSweep.undeclaredFields());
        check.that(BoundedSweep.exceededBounds(sim).isEmpty(),
                "and every declared maximum is evaluated against the live model rather than trusted: "
                        + BoundedSweep.exceededBounds(sim));
        check.that(BoundedSweep.boundedQueueFieldCount() >= 8,
                "the model's work lists really are bounded queues (" + BoundedSweep.boundedQueueFieldCount()
                        + " across " + BoundedSweep.sweptClassCount() + " classes)");
        check.violates(() -> new BoundedQueue<String>("unbounded", 0, BoundedQueue.Overflow.DROP_OLDEST, null),
                "no unbounded queue", "an unbounded queue cannot be constructed");
        check.violates(() -> new CausalJournal(0, 1, 1, 1, 1), "must be bounded",
                "the causal journal cannot be given unbounded retention");
        check.violates(() -> new TopologyJobs(8, 2, 4), "must be at least pending capacity",
                "a completion queue too small to hold everything in flight is refused, because a "
                        + "finished job that cannot be recorded would strand its region");
        check.violates(() -> new Sim(new Sim.Config(8, 16, 64, 128, 64, 32, 32, 16, 8, 8, 4, 8,
                        16, 16, 16, 16, 16, 1, 8, 8, 20, 1, 6, 64)),
                "worst-case per-tick demand",
                "an acknowledgement channel too small for the tick's worst-case demand is refused at "
                        + "construction, because C1 promises every answered envelope its acknowledgement "
                        + "in the same tick and a refused enqueue would lose the outcome with no retry");
        // A capacity of 1 is refused by any formula evaluating to 2 or more, so
        // it proves nothing about the arithmetic. This one is the smallest
        // channel a *correct* formula accepts and a formula that counts the
        // fence once does not: 32 superseded + 16 validated + 2 * 64 evicted.
        check.violates(() -> new Sim(new Sim.Config(8, 16, 64, 128, 64, 32, 32, 16, 8, 8, 4, 8,
                        16, 16, 16, 16, 16, 175, 8, 8, 20, 1, 6, 64)),
                "worst-case per-tick demand of 176",
                "and the declared worst case counts both fence phases: a channel of 175 is refused, "
                        + "because G4 permits a lifecycle departure in P0 and again in P8 and the "
                        + "transport can refill both queues in between");
        verifyFullAckDemand(check);

        check.violates(() -> Immutability.assertCrossThreadSafe("frame",
                        new PhysicsBridge.ActuatorFrame(1L, 1L, 1L, 1L, 1L,
                                new java.util.ArrayList<>(List.of(1.0)))),
                "mutable collection", "a mutable collection cannot cross the physics thread boundary");
        check.violates(() -> Immutability.assertCrossThreadSafe("frame",
                        new PhysicsBridge.ActuatorFrame(1L, 1L, 1L, 1L, 1L,
                                java.util.Collections.unmodifiableList(new java.util.ArrayList<>(List.of(1.0))))),
                "unmodifiable view",
                "an unmodifiable view over a collection the sender still owns is refused, because the "
                        + "sender can still mutate it while physics reads it");
        check.violates(() -> Immutability.assertCrossThreadSafe("frame", new StringBuilder("mutable")),
                "not a record", "an arbitrary mutable object cannot cross the physics thread boundary");
        check.violates(() -> Immutability.assertCrossThreadSafe("frame", new long[] {1L}),
                "mutable array", "an array cannot cross the physics thread boundary");

        ReplicationBuilder.Observer science = new ReplicationBuilder.Observer(
                100L, 1L, "science", Set.of("thrust"));
        check.violates(() -> sim.replication.assertNoHiddenFields(science,
                        new ReplicationBuilder.Payload(100L, ReplicationBuilder.StreamClass.SENSOR_KNOWLEDGE,
                                "contact:2", Map.of("enemyShieldFrequency", 42L), List.of(), Map.of())),
                "unentitled field", "an unentitled field cannot be serialised to an observer");

        check.violates(() -> sim.lifecycle.classify("something-new"), "unclassified lifecycle error kind",
                "an error with no declared class is refused rather than swallowed");
        check.equal(sim.lifecycle.classify("persistence-write-failed"),
                LifecycleRegistry.ErrorClass.FATAL_FOR_SHIP, "a fatal error class is declared, not implied");
        check.equal(sim.lifecycle.classify("job-queue-full"), LifecycleRegistry.ErrorClass.TRANSIENT,
                "a transient error class is declared");
        check.equal(sim.lifecycle.classify("topology-rebuild-failed"), LifecycleRegistry.ErrorClass.DEGRADED,
                "a degraded error class is declared");

        Map<Phase, Runnable> probes = new EnumMap<>(Phase.class);
        probes.put(Phase.P3_INGEST_COMMANDS, () -> {
            sim.engine.withStateReadsClosed("adversarial probe", () -> {
                check.violates(() -> sim.state.read(sim.engine, "ship:1", "thrust", 0L), "read barrier",
                        "early validation stages cannot use state reads as an existence oracle");
                return null;
            });
            check.violates(() -> sim.engine.enterPhase(Phase.P8_COMMIT), "phase order violated",
                    "a phase cannot be skipped to reach the commit stage early");
        });
        probes.put(Phase.P6_SOLVE_SYSTEMS, () -> {
            check.violates(() -> sim.state.mutateStructural(sim.engine, "hull:1", "hullFore", 1L, "adv"),
                    "structure is frozen", "a solver cannot change structure mid-tick");
            check.violates(() -> sim.lifecycle.transition(sim.engine, 1L,
                            LifecycleRegistry.State.RECONCILING, "adv"),
                    "lifecycle moves only in", "lifecycle cannot move inside a solver phase");
        });
        probes.put(Phase.P7_RESOLVE_INTERACTIONS, () -> check.violates(
                () -> sim.physics.publishCommandFrame(sim.engine, new PhysicsBridge.ActuatorFrame(
                        1L, sim.lifecycle.epoch(1L), 9_999L, sim.engine.tick(), 1L, List.of(1.0))),
                "only permitted in", "an actuator frame cannot be published before the tick has committed"));
        probes.put(Phase.P8_COMMIT, () -> check.violates(
                () -> sim.lifecycle.transition(sim.engine, 1L, LifecycleRegistry.State.UNTRACKED, "adv"),
                "illegal ship lifecycle transition", "an undeclared lifecycle transition is refused"));
        probes.put(Phase.P9_DERIVE_REPLICATION, () -> {
            check.violates(() -> sim.state.stagedPlans(sim.engine), "staged plans read",
                    "replication cannot read a plan that was never committed");
            check.violates(() -> sim.journal.append(sim.engine, 1L, 0L, "adv", "x", "s", "r",
                            Map.of(), Map.of(), "x", Set.of(CausalJournal.Consumer.PRESENTATION),
                            CausalJournal.Severity.INFO),
                    "they do not write it", "the replication phase cannot author causal history");
        });
        sim.tick(null, probes);

        long tactical = sim.commands.openSession(950L, 50L, CommandPipeline.ActorKind.PLAYER, Set.of(1L))
                .incarnation();
        sim.commands.claimLease(1L, "tactical", 950L, tactical);
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 1L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "tactical", 0L, Map.of()));
        sim.tick();
        check.equal(sim.lastCommands.rejected().get(0).reason(), CommandPipeline.Rejection.NO_PERMISSION,
                "an ungranted capability is refused even from an authenticated station holder");

        sim.declareShip(2L, 100L, 50L, 50L);
        activate(sim, 2L);
        sim.commands.grant(50L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 2L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "tactical", 2L, Map.of()));
        sim.tick();
        CommandPipeline.Rejection undiscovered = sim.lastCommands.rejected().get(0).reason();
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 3L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "tactical", 999L, Map.of()));
        sim.tick();
        CommandPipeline.Rejection absent = sim.lastCommands.rejected().get(0).reason();
        check.equal(undiscovered, CommandPipeline.Rejection.TARGET_UNAVAILABLE,
                "an existing but undiscovered target is TARGET_UNAVAILABLE");
        check.equal(absent, undiscovered,
                "an absent target is indistinguishable from an undiscovered one, so rejection is no oracle");

        sim.commands.grantSensorContact(50L, 2L);
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 4L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "tactical", 2L, Map.of()));
        sim.tick();
        check.equal(sim.lastCommands.accepted().size(), 1,
                "the same request succeeds once the observer has earned the contact");
        check.equal(sim.state.read(sim.engine, "ship:1", "lockedTarget", -1L), 2L,
                "and its APPLIED acknowledgement describes a committed effect — the lock is "
                        + "authoritative state written by the kind's real handler, not an "
                        + "acknowledgement with nothing behind it");

        // The remaining rejection stages must be reachable, not decorative.
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 5L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "", 2L, Map.of()));
        sim.tick();
        check.equal(sim.lastCommands.rejected().get(0).reason(), CommandPipeline.Rejection.WRONG_CONTEXT,
                "a player command naming no station has no context; remote and proximity contexts "
                        + "are Issue #6's proximity port");
        sim.resourceAvailability.put(CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name(), 0L);
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 6L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "tactical", 2L, Map.of()));
        sim.tick();
        check.equal(sim.lastCommands.rejected().get(0).reason(),
                CommandPipeline.Rejection.INSUFFICIENT_RESOURCE,
                "an exhausted resource refuses the command at stage 10 rather than applying it anyway");
        sim.resourceAvailability.remove(CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        sim.queueStructureEvent(new Sim.StructureEvent(1L, "componentsOnline", 0L, "core:ship1",
                "sensor suite disabled"));
        sim.tick();
        sim.commands.submit(new CommandPipeline.Envelope(950L, tactical, 7L,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "tactical", 2L, Map.of()));
        sim.tick();
        check.equal(sim.lastCommands.rejected().get(0).reason(),
                CommandPipeline.Rejection.COMPONENT_UNAVAILABLE,
                "a command whose executing component is offline is refused at stage 10");

        return new Result("adversarial-invariants",
                "Issue #2 required experiment: adversarial review for hidden client authority, "
                        + "unbounded queues, and mutable cross-thread state",
                check.passed(), sim.engine.trace().render());
    }

    // ------------------------------------------------------------------
    // Budgets and backpressure
    // ------------------------------------------------------------------

    private static Result budgetAndBackpressure() {
        Check check = new Check();
        // Deliberately tight: a two-mutation commit budget, a four-slot action
        // queue, and a two-slot topology queue, so every backpressure path is
        // reached rather than merely declared. The two ship ids are deliberately
        // NOT adjacent — revision 3's rotation used a modulus under which ids 1
        // and 6 shared a rank forever, and its scenario used 1 and 2, the one
        // case where that rotation happened to work.
        Sim sim = new Sim(new Sim.Config(8, 16, 64, 128, 64, 8, 4, 32, 8, 8, 4, 2, 4,
                16, 8, 16, 16, 64, 2, 8, 20, 1, 6, 64));
        sim.declareShip(1L, 30L, 10L, 10L);
        sim.declareShip(6L, 30L, 10L, 10L);
        sim.replication.subscribe(sim.engine, new ReplicationBuilder.Observer(
                100L, 1L, "engineering", Set.of("thrust")));
        activate(sim, 1L);
        activate(sim, 6L);
        Trace trace = sim.engine.trace();

        // Sustained pressure: ship 1 takes an interaction larger than the whole
        // budget every tick, ship 6 takes a small one. Without a collision-free
        // rotation the deterministic order hands the forward-progress slot to
        // ship 1 every tick and ship 6 never resolves at all — starvation
        // dressed as backpressure.
        int shipTwoResolvedOn = 0;
        for (int index = 0; index < 8; index++) {
            sim.queueHit(new Sim.Hit("big-" + index, 1L, "fore", 40L));
            sim.queueHit(new Sim.Hit("small-" + index, 6L, "fore", 4L));
            sim.tick();
            if (sim.lastCommittedPlans.stream().anyMatch(plan -> plan.shipId() == 6L)) {
                shipTwoResolvedOn++;
            }
        }
        check.that(trace.count("INTERACTION_ADMITTED_OVER_BUDGET") > 0,
                "an interaction larger than the whole budget is still admitted first, so backpressure "
                        + "cannot starve it forever");
        check.that(shipTwoResolvedOn > 0,
                "and the ship behind it is not starved: the admission order rotates over the ship's "
                        + "index in the active set, so ship 6's interactions resolved on "
                        + shipTwoResolvedOn + " of 8 ticks under sustained over-budget pressure from "
                        + "ship 1, with ids that a modulus-based rotation would have collided");
        check.equal(trace.count("OUTCOME_NOT_JOURNALLED"), 0L,
                "no outcome is journalled for a plan that did not commit");
        check.that(trace.count("INTERACTION_DEFERRED") > 0,
                "work beyond the budget is deferred rather than dropped");

        long incarnation = openHelm(sim, 900L, 10L, 1L, CommandPipeline.CommandKind.SET_THROTTLE,
                CommandPipeline.CommandKind.REQUEST_TARGET_LOCK);
        for (int index = 0; index < 6; index++) {
            sim.commands.submit(throttle(sim, 900L, incarnation, 10L + index, 1L, (long) index));
        }
        check.that(sim.commands.coalescedCommands() >= 5,
                "superseded desired-state commands coalesce onto one slot");
        sim.tick();
        check.that(sim.acksForLastTick().stream().anyMatch(ack -> ack.outcome().equals("REJECTED:SUPERSEDED")),
                "a superseded command is acknowledged as SUPERSEDED rather than vanishing");
        check.equal(sim.duplicateAcksRefused, 0L,
                "and no command receives two contradictory acknowledgements");

        boolean refused = false;
        for (int index = 0; index < 12; index++) {
            if (!sim.commands.submit(new CommandPipeline.Envelope(900L, incarnation, 100L + index,
                    CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "helm", 0L, Map.of()))) {
                refused = true;
            }
        }
        check.that(refused, "action commands never coalesce; a full action queue refuses new work");

        Map<Phase, Runnable> flood = new EnumMap<>(Phase.class);
        flood.put(Phase.P2_APPLY_STRUCTURE_EVENTS, () -> {
            for (int index = 0; index < 12; index++) {
                sim.state.markStructureDirty(sim.engine, "zone" + index + ":ship1");
            }
        });
        sim.tick(null, flood);
        check.that(trace.count("TOPOLOGY_JOB_REFUSED") > 0,
                "topology scheduling refuses work beyond its bounded queue and reports it");
        for (int index = 2; index < 12; index++) {
            check.that(sim.state.isRegionDirty("zone" + index + ":ship1"),
                    "refused topology region zone" + index + ":ship1 remains exactly dirty");
        }

        check.that(sim.replication.allQueuesWithinCapacity(),
                "every outbound and resync queue stays inside its declared capacity");
        check.that(sim.journal.retainedDetail() <= sim.journal.globalDetailCapacity(),
                "causal journal retention stays inside its global budget");
        check.equal(sim.journal.droppedFacts(), 0L, "and does so without destroying a fact");
        check.that(BoundedSweep.exceededBounds(sim).isEmpty(),
                "every declared collection bound holds under backpressure: "
                        + BoundedSweep.exceededBounds(sim));

        return new Result("budget-and-backpressure",
                "Issue #2 performance consideration: budgets, queues, coalescing, and backpressure "
                        + "attachment points are enforceable",
                check.passed(), trace.render());
    }

    private static Result revisionSixRegressions() {
        Check check = new Check();
        Sim traceCarrier = Sim.standard();

        // Session leases belong to one connection incarnation, even when two
        // live connections authenticate as the same actor.
        Sim leases = Sim.standard();
        leases.declareShip(1L, 100L, 50L, 50L);
        activate(leases, 1L);
        CommandPipeline.Session closing = leases.commands.openSession(
                100L, 77L, CommandPipeline.ActorKind.PLAYER, Set.of(1L));
        CommandPipeline.Session leaseOwner = leases.commands.openSession(
                101L, 77L, CommandPipeline.ActorKind.PLAYER, Set.of(1L));
        leases.commands.grant(77L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        check.that(leases.commands.claimLease(1L, "helm", leaseOwner.sessionId(), leaseOwner.incarnation()),
                "the second same-actor session acquires the helm lease in its own incarnation");
        leases.commands.closeSession(closing.sessionId());
        check.equal(leases.commands.leaseHolder(1L, "helm"), Long.valueOf(77L),
                "closing a different same-actor session does not revoke the owner's lease");
        check.that(leases.commands.submit(throttle(leases, leaseOwner.sessionId(),
                        leaseOwner.incarnation(), 1L, 1L, 4L)),
                "the surviving lease owner can still submit after its sibling session closes");
        leases.tick();
        check.equal(leases.lastCommands.accepted().size(), 1,
                "the surviving same-actor session retains a valid session-owned lease");
        check.equal(leases.state.read(leases.engine, "ship:1", "throttle", -1L), 4L,
                "the retained lease authorises the command's real state change");
        traceCarrier = leases;

        // A low-id session cannot consume every validation slot forever. The
        // higher-id desired-state envelope stays queued while the low-id action
        // session refills all sixteen validation slots before every tick.
        Sim fair = new Sim(fixtureConfig(4, 64, 8, 64, 8, 16, 128, 16));
        fair.declareShip(1L, 100L, 50L, 50L);
        activate(fair, 1L);
        CommandPipeline.Session low = fair.commands.openSession(
                1L, 10L, CommandPipeline.ActorKind.NPC, Set.of(1L));
        CommandPipeline.Session high = fair.commands.openSession(
                2L, 20L, CommandPipeline.ActorKind.NPC, Set.of(1L));
        fair.commands.grant(10L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        fair.commands.grant(20L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        check.that(fair.commands.submit(new CommandPipeline.Envelope(
                        high.sessionId(), high.incarnation(), 1L,
                        CommandPipeline.CommandKind.SET_THROTTLE, 1L, "", 0L,
                        Map.of("throttle", 6L))),
                "the higher-id session's desired-state command is queued");
        boolean higherSessionReached = false;
        long lowSequence = 1L;
        for (int round = 0; round < 3; round++) {
            for (int index = 0; index < 16; index++) {
                fair.commands.submit(new CommandPipeline.Envelope(
                        low.sessionId(), low.incarnation(), lowSequence++,
                        CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "", 0L, Map.of()));
            }
            fair.tick();
            higherSessionReached |= fair.lastCommands.accepted().stream()
                    .anyMatch(command -> command.actorId() == 20L);
        }
        check.that(higherSessionReached,
                "the fair-session cursor admits the higher-id session within a bounded queued-session rotation");

        // The selected session must be removed from inside a queue, not replaced
        // by whichever other session happens to own that queue's raw head.
        Sim crossedHeads = new Sim(fixtureConfig(8, 8, 8, 64, 8, 16, 128, 16));
        crossedHeads.declareShip(1L, 100L, 50L, 50L);
        activate(crossedHeads, 1L);
        CommandPipeline.Session crossedLow = crossedHeads.commands.openSession(
                1L, 1_000L, CommandPipeline.ActorKind.NPC, Set.of(1L));
        CommandPipeline.Session crossedHigh = crossedHeads.commands.openSession(
                2L, 2_000L, CommandPipeline.ActorKind.NPC, Set.of(1L));
        crossedHeads.commands.grant(1_000L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        crossedHeads.commands.grant(1_000L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        crossedHeads.commands.grant(2_000L, CommandPipeline.CommandKind.SET_THROTTLE.name());
        crossedHeads.commands.grant(2_000L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        CommandPipeline.Envelope highAction = new CommandPipeline.Envelope(
                2L, crossedHigh.incarnation(), 1L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK,
                1L, "", 0L, Map.of());
        CommandPipeline.Envelope lowAction = new CommandPipeline.Envelope(
                1L, crossedLow.incarnation(), 1L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK,
                1L, "", 0L, Map.of());
        CommandPipeline.Envelope lowDesired = new CommandPipeline.Envelope(
                1L, crossedLow.incarnation(), 2L, CommandPipeline.CommandKind.SET_THROTTLE,
                1L, "", 0L, Map.of("throttle", 1L));
        CommandPipeline.Envelope highDesired = new CommandPipeline.Envelope(
                2L, crossedHigh.incarnation(), 2L, CommandPipeline.CommandKind.SET_THROTTLE,
                1L, "", 0L, Map.of("throttle", 2L));
        crossedHeads.commands.submit(highAction);
        crossedHeads.commands.submit(lowAction);
        crossedHeads.commands.submit(lowDesired);
        crossedHeads.commands.submit(highDesired);
        crossedHeads.tick();
        check.equal(crossedHeads.lastCommands.accepted().size(), 4,
                "fair selective polling accepts both sessions in their own sequence order");
        check.equal(crossedHeads.commands.rejections(CommandPipeline.Rejection.REPLAY_OR_SEQUENCE), 0L,
                "crossed queue heads cannot manufacture a replay by polling the wrong session");

        // Refusing a full action queue does not consume the sequence number.
        Sim retry = new Sim(fixtureConfig(4, 1, 8, 64, 8, 16, 128, 16));
        retry.declareShip(1L, 100L, 50L, 50L);
        activate(retry, 1L);
        CommandPipeline.Session retrying = retry.commands.openSession(
                7L, 70L, CommandPipeline.ActorKind.NPC, Set.of(1L));
        retry.commands.grant(70L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        CommandPipeline.Envelope firstAction = new CommandPipeline.Envelope(
                7L, retrying.incarnation(), 1L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK,
                1L, "", 0L, Map.of());
        CommandPipeline.Envelope refusedAction = new CommandPipeline.Envelope(
                7L, retrying.incarnation(), 2L, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK,
                1L, "", 0L, Map.of());
        check.that(retry.commands.submit(firstAction), "the one-slot action queue accepts sequence 1");
        check.that(!retry.commands.submit(refusedAction), "the full action queue refuses sequence 2");
        retry.tick();
        check.that(retry.commands.submit(refusedAction),
                "sequence 2 can be resubmitted after capacity returns because refusal did not advance its watermark");

        // Eleven supersessions fill four records and collapse the other seven
        // into bounded diagnostic accounting (not a client acknowledgement).
        Sim collapsed = new Sim(fixtureConfig(4, 4, 8, 64, 8, 16, 128, 16));
        collapsed.declareShip(1L, 100L, 50L, 50L);
        activate(collapsed, 1L);
        long collapsedIncarnation = openHelm(
                collapsed, 30L, 300L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        for (int index = 0; index < 12; index++) {
            collapsed.commands.submit(throttle(
                    collapsed, 30L, collapsedIncarnation, index + 1L, 1L, index));
        }
        check.equal(collapsed.commands.supersededPendingCount(), 4,
                "eleven supersessions retain exactly the four bounded detail records");
        check.equal(collapsed.commands.unreportedSupersessions(30L), 7L,
                "the other seven supersessions survive as an exact diagnostic count");
        collapsed.tick();
        check.that(collapsed.engine.trace().entries().stream().anyMatch(entry ->
                        entry.kind().equals("COMMAND_SUPERSEDED_COLLAPSED")
                                && entry.detail().contains("session=30 count=7")),
                "the collapsed supersession diagnostic emits the exact count before clearing it");

        // Shape validation and its scoped early-read barrier are both exercised
        // through ordinary validation, not only by directly probing the scope.
        Sim shape = Sim.standard();
        shape.declareShip(1L, 100L, 50L, 50L);
        activate(shape, 1L);
        long shapeIncarnation = openHelm(
                shape, 40L, 400L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        long throttleBeforeMalformed = shape.state.read(shape.engine, "ship:1", "throttle", -1L);
        long scopesBeforeValidation = shape.engine.stateReadScopesEntered();
        shape.commands.submit(throttle(
                shape, 40L, shapeIncarnation, 1L, 1L, 5_000_000_000L));
        shape.tick();
        check.equal(shape.lastCommands.rejected().stream().map(CommandPipeline.Rejected::reason)
                        .findFirst().orElse(null), CommandPipeline.Rejection.MALFORMED,
                "a five-billion throttle is rejected as MALFORMED");
        check.equal(shape.state.read(shape.engine, "ship:1", "throttle", -1L),
                throttleBeforeMalformed, "a malformed throttle cannot change authoritative state");
        check.that(shape.engine.stateReadScopesEntered() > scopesBeforeValidation,
                "ordinary command evaluation enters the scoped early-state-read barrier");
        shape.engine.withStateReadsClosed("revision-six direct scope witness", () -> {
            check.violates(() -> shape.state.read(shape.engine, "ship:1", "throttle", -1L),
                    "read barrier", "the scoped operation itself refuses an authoritative state read");
            return null;
        });
        check.that(java.util.Arrays.stream(CommandPipeline.Rejection.values()).noneMatch(reason ->
                        reason.name().equals("NO_HANDLER") || reason.name().equals("SERVER_BUSY")
                                || reason.name().equals("INTERNAL_ERROR")),
                "runtime rejection reasons contain no enum-only placeholder outcomes");
        // Observer admission is enforced before any of the six queue objects are allocated.
        Sim observerAdmission = new Sim(fixtureConfig(4, 4, 2, 2, 8, 16, 128, 16));
        check.that(observerAdmission.replication.subscribe(observerAdmission.engine,
                        new ReplicationBuilder.Observer(1L, 1L, "helm", Set.of("throttle"))),
                "the first observer is admitted");
        check.that(observerAdmission.replication.subscribe(observerAdmission.engine,
                        new ReplicationBuilder.Observer(2L, 1L, "engineering", Set.of("thrust"))),
                "the observer limit admits its final available slot");
        check.that(!observerAdmission.replication.subscribe(observerAdmission.engine,
                        new ReplicationBuilder.Observer(3L, 1L, "science", Set.of("shieldFore"))),
                "an observer beyond the configured live limit is refused before allocation");
        check.equal(observerAdmission.replication.observerCount(), 2,
                "observer refusal leaves the live registry at exactly its configured limit");
        check.equal(observerAdmission.replication.outboundQueueSetCount(), 2,
                "observer refusal creates no outbound queue set");
        check.equal(observerAdmission.replication.totalOutboundQueueCount(), 12,
                "two admitted observers own exactly six stream queues each");
        check.equal(BoundedSweep.evaluatedMaximum(
                        observerAdmission, "ReplicationBuilder.observers"), 2,
                "the live sweep derives its observer maximum from configuration");
        check.equal(BoundedSweep.evaluatedNestedMaximum(
                        observerAdmission, "ReplicationBuilder.outbound"), 12,
                "the live sweep derives the nested queue maximum from observer limit times stream classes");
        check.that(BoundedSweep.exceededBounds(observerAdmission).isEmpty(),
                "the admission-time observer bound and all derived sweep maxima agree");

        // A causal stream refuses overflow and preserves its original journal references.
        Sim causal = new Sim(fixtureConfig(4, 4, 2, 4, 8, 16, 128, 16));
        causal.declareShip(1L, 100L, 50L, 50L);
        activate(causal, 1L);
        causal.replication.subscribe(causal.engine,
                new ReplicationBuilder.Observer(10L, 1L, "tactical", Set.of("shieldFore")));
        causal.queueHit(new Sim.Hit("causal-1", 1L, "fore", 1L));
        causal.tick();
        causal.queueHit(new Sim.Hit("causal-2", 1L, "fore", 1L));
        causal.tick();
        List<ReplicationBuilder.Payload> originalCausal = causal.replication.queuedFor(
                10L, ReplicationBuilder.StreamClass.CAUSAL_EVENT);
        check.equal(originalCausal.size(), 2,
                "two ticks fill the two-slot causal stream with two distinct payloads");
        check.that(!originalCausal.get(0).journalSequences().isEmpty()
                        && !originalCausal.get(1).journalSequences().isEmpty()
                        && !originalCausal.get(0).journalSequences()
                                .equals(originalCausal.get(1).journalSequences()),
                "the filled causal queue retains the two original journal-reference sets");
        long causalRefusalsBefore = causal.replication.causalEventsRefused();
        causal.queueHit(new Sim.Hit("causal-3", 1L, "fore", 1L));
        causal.tick();
        check.equal(causal.replication.causalEventsRefused() - causalRefusalsBefore, 1L,
                "the third causal payload increments the refusal count exactly once");
        check.that(causal.replication.resyncRequired(10L),
                "causal overflow requires an observer resync");
        check.equal(causal.replication.queuedFor(
                        10L, ReplicationBuilder.StreamClass.CAUSAL_EVENT), originalCausal,
                "causal overflow leaves both original journal-reference payloads queued");

        // Durable state is coalesced to one newest payload rather than duplicated.
        Sim durable = new Sim(fixtureConfig(4, 4, 2, 4, 8, 16, 128, 16));
        durable.declareShip(1L, 100L, 50L, 50L);
        activate(durable, 1L);
        durable.replication.subscribe(durable.engine,
                new ReplicationBuilder.Observer(11L, 1L, "helm", Set.of("throttle")));
        long durableIncarnation = openHelm(
                durable, 50L, 500L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        for (long value = 1L; value <= 3L; value++) {
            durable.commands.submit(throttle(
                    durable, 50L, durableIncarnation, value, 1L, value));
            durable.tick();
        }
        List<ReplicationBuilder.Payload> durableQueued = durable.replication.queuedFor(
                11L, ReplicationBuilder.StreamClass.DURABLE_DELTA);
        check.equal(durableQueued.size(), 1,
                "repeated same-stream durable updates coalesce to exactly one payload");
        check.equal(durableQueued.get(0).fields().get("throttle"), Long.valueOf(3L),
                "the one durable payload carries the newest authoritative value");

        // The weakest aggregate is folded: a high-count hot key must survive.
        Sim retentionOrder = new Sim(fixtureConfig(4, 4, 8, 64, 1, 3, 3, 16));
        retentionOrder.declareShip(1L, 100L, 50L, 50L);
        activate(retentionOrder, 1L);
        Map<Phase, Runnable> retentionEvents = new EnumMap<>(Phase.class);
        retentionEvents.put(Phase.P8_COMMIT, () -> {
            for (int index = 0; index < 24; index++) {
                retentionOrder.journal.append(retentionOrder.engine, 1L, 0L,
                        "hot", "hot-" + index, "system", "region",
                        Map.of(), Map.of(), "x", Set.of(CausalJournal.Consumer.DIAGNOSTIC),
                        CausalJournal.Severity.INFO);
            }
            for (String kind : List.of("rare0", "rare1", "novel0", "novel1")) {
                retentionOrder.journal.append(retentionOrder.engine, 1L, 0L,
                        kind, kind, "system", "region",
                        Map.of(), Map.of(), "x", Set.of(CausalJournal.Consumer.DIAGNOSTIC),
                        CausalJournal.Severity.INFO);
            }
        });
        retentionOrder.tick(null, retentionEvents);
        List<CausalJournal.Aggregate> orderedAggregates =
                retentionOrder.journal.aggregatesForShip(1L);
        check.equal(orderedAggregates.stream().filter(aggregate ->
                        aggregate.causeKind().equals("hot")).findFirst()
                        .orElseThrow(() -> new SpecViolation("hot aggregate was folded")).count(), 24L,
                "the hot aggregate survives with its exact count of 24");
        check.that(orderedAggregates.stream().noneMatch(aggregate ->
                        aggregate.causeKind().equals("rare0")),
                "rare0 is the weakest key selected for folding");
        check.equal(orderedAggregates.stream().filter(aggregate ->
                        aggregate.causeKind().equals("rare1")).findFirst()
                        .orElseThrow(() -> new SpecViolation("rare1 aggregate missing")).count(), 1L,
                "rare1 survives with its exact count of one");
        check.equal(orderedAggregates.stream().filter(aggregate ->
                        aggregate.causeKind().equals("other")).findFirst()
                        .orElseThrow(() -> new SpecViolation("residual aggregate missing")).count(), 2L,
                "the residual contains exactly rare0 and the first novel event");
        // P7 stages plans only; direct system mutation remains phase-illegal.
        Sim phaseGuard = Sim.standard();
        phaseGuard.declareShip(1L, 100L, 50L, 50L);
        activate(phaseGuard, 1L);
        long throttleBeforeP7 = phaseGuard.state.read(
                phaseGuard.engine, "ship:1", "throttle", -1L);
        Map<Phase, Runnable> p7Mutation = new EnumMap<>(Phase.class);
        p7Mutation.put(Phase.P7_RESOLVE_INTERACTIONS, () ->
                check.violates(() -> phaseGuard.state.mutateSystem(
                                phaseGuard.engine, "ship:1", "throttle", 99L, "illegal-p7"),
                        "system state changes only",
                        "P7 rejects a direct throttle mutation"));
        phaseGuard.tick(null, p7Mutation);
        check.equal(phaseGuard.state.read(phaseGuard.engine, "ship:1", "throttle", -1L),
                throttleBeforeP7, "the refused P7 mutation leaves throttle unchanged");

        // Once an over-budget first plan consumes the forward-progress slot,
        // explicit exhausted state — not a redundant numeric clamp — governs
        // every later admission, including a smaller plan that would otherwise fit.
        Sim exhaustedBudget = new Sim(config(2, 4, 8, 16, 64, 128, 16, 1));
        exhaustedBudget.declareShip(1L, 100L, 0L, 50L);
        activate(exhaustedBudget, 1L);
        exhaustedBudget.queueHit(new Sim.Hit("a-over-budget", 1L, "fore", 100L));
        exhaustedBudget.queueHit(new Sim.Hit("b-smaller", 1L, "aft", 1L));
        exhaustedBudget.tick();
        check.equal(exhaustedBudget.lastCommittedPlans.size(), 1,
                "budget-exhausted state prevents a later smaller plan from being admitted");
        check.equal(exhaustedBudget.pendingInteractionCount(), 1,
                "the later smaller plan remains queued rather than bypassing exhausted state");

        // A structure event against DISCOVERED work is deferred, not discarded.
        Sim deferredStructure = new Sim(config(8, 16, 8, 16, 64, 128, 16, 6));
        deferredStructure.declareShip(1L, 100L, 50L, 50L);
        deferredStructure.tick();
        check.equal(deferredStructure.lifecycle.state(1L), LifecycleRegistry.State.DISCOVERED,
                "the deferred-event fixture keeps the ship DISCOVERED");
        long deferredHullBefore = deferredStructure.state.read(
                deferredStructure.engine, "hull:1", "hullFore", -1L);
        long deferredVersionBefore = deferredStructure.state.version("hull:1");
        deferredStructure.queueStructureEvent(new Sim.StructureEvent(
                1L, "hullFore", 7L, "deferred:ship1", "inactive edit"));
        deferredStructure.tick();
        check.equal(deferredStructure.state.read(
                        deferredStructure.engine, "hull:1", "hullFore", -1L), deferredHullBefore,
                "a DISCOVERED ship's deferred structure event does not mutate hull");
        check.equal(deferredStructure.state.version("hull:1"), deferredVersionBefore,
                "a DISCOVERED ship's deferred structure event does not advance the hull version");
        check.equal(deferredStructure.structureEventBacklog(), 1,
                "the deferred structure event remains queued under the bounded examined-work budget");
        activate(deferredStructure, 1L);
        deferredStructure.tick();
        check.equal(deferredStructure.state.read(
                        deferredStructure.engine, "hull:1", "hullFore", -1L), 7L,
                "the deferred structure event applies once the ship becomes ACTIVE");

        // Inactive topology and queue-full topology retain the exact obligations.
        Sim inactiveTopology = new Sim(config(8, 16, 8, 16, 64, 128, 16, 6));
        inactiveTopology.declareShip(1L, 100L, 50L, 50L);
        inactiveTopology.tick();
        Map<Phase, Runnable> inactiveDirty = new EnumMap<>(Phase.class);
        inactiveDirty.put(Phase.P2_APPLY_STRUCTURE_EVENTS, () ->
                inactiveTopology.state.markStructureDirty(
                        inactiveTopology.engine, "inactive:ship1"));
        inactiveTopology.tick(null, inactiveDirty);
        check.that(inactiveTopology.state.isRegionDirty("inactive:ship1"),
                "the exact inactive topology region inactive:ship1 remains dirty");

        Sim refusedTopology = new Sim(new Sim.Config(
                8, 16, 64, 128, 64, 8, 4, 16, 8, 8, 4, 2, 4, 16, 16, 16,
                16, 192, 8, 8, 20, 1, 6, 64));
        refusedTopology.declareShip(1L, 100L, 50L, 50L);
        activate(refusedTopology, 1L);
        Map<Phase, Runnable> sevenRegions = new EnumMap<>(Phase.class);
        sevenRegions.put(Phase.P2_APPLY_STRUCTURE_EVENTS, () -> {
            for (int index = 0; index < 7; index++) {
                refusedTopology.state.markStructureDirty(
                        refusedTopology.engine, "refused" + index + ":ship1");
            }
        });
        refusedTopology.tick(null, sevenRegions);
        for (int index = 2; index < 7; index++) {
            check.that(refusedTopology.state.isRegionDirty("refused" + index + ":ship1"),
                    "queue-full obligation refused" + index + ":ship1 remains exactly dirty");
        }

        // Completed-result rejection reasons are independent and exact.
        Sim epochTopology = Sim.standard();
        epochTopology.declareShip(1L, 100L, 50L, 50L);
        activate(epochTopology, 1L);
        epochTopology.queueStructureEvent(new Sim.StructureEvent(
                1L, "conduitsOnline", 7L, "epoch:ship1", "epoch fixture"));
        epochTopology.tick();
        epochTopology.jobs.advanceWorkers();
        long epochRejectionsBefore =
                epochTopology.jobs.rejections(TopologyJobs.RejectReason.EPOCH_CHANGED);
        long epochPublishedBefore = epochTopology.jobs.published();
        Map<Phase, Runnable> changeEpochAfterP0 = new EnumMap<>(Phase.class);
        changeEpochAfterP0.put(Phase.P0_RECONCILE_LIFECYCLE, () -> {
            epochTopology.lifecycle.transition(epochTopology.engine, 1L,
                    LifecycleRegistry.State.RECONCILING, "epoch fixture");
            epochTopology.lifecycle.transition(epochTopology.engine, 1L,
                    LifecycleRegistry.State.ACTIVE, "epoch fixture restored");
        });
        epochTopology.tick(null, changeEpochAfterP0);
        check.equal(epochTopology.jobs.rejections(TopologyJobs.RejectReason.EPOCH_CHANGED)
                        - epochRejectionsBefore, 1L,
                "a completed job whose active owner changed epoch is rejected exactly EPOCH_CHANGED");
        check.equal(epochTopology.jobs.published() - epochPublishedBefore, 0L,
                "the epoch-changed topology result is not published");

        Sim inactiveResult = Sim.standard();
        inactiveResult.declareShip(1L, 100L, 50L, 50L);
        activate(inactiveResult, 1L);
        inactiveResult.queueStructureEvent(new Sim.StructureEvent(
                1L, "conduitsOnline", 7L, "inactive-result:ship1", "inactive result fixture"));
        inactiveResult.tick();
        inactiveResult.jobs.advanceWorkers();
        long inactiveRejectionsBefore =
                inactiveResult.jobs.rejections(TopologyJobs.RejectReason.SHIP_NOT_ACTIVE);
        long inactivePublishedBefore = inactiveResult.jobs.published();
        inactiveResult.unload(1L);
        inactiveResult.tick();
        check.equal(inactiveResult.jobs.rejections(TopologyJobs.RejectReason.SHIP_NOT_ACTIVE)
                        - inactiveRejectionsBefore, 1L,
                "a completed job whose owner departed is rejected exactly SHIP_NOT_ACTIVE");
        check.equal(inactiveResult.jobs.published() - inactivePublishedBefore, 0L,
                "the inactive-owner topology result is not published");

        Sim sweepProbe = Sim.standard();
        for (long shipId = 1L; shipId <= 65L; shipId++) {
            sweepProbe.loadedShips.add(shipId);
        }
        BoundedSweep.Finding expectedLoadedFinding = new BoundedSweep.Finding(
                "Sim.loadedShips", "65 exceeds evaluated maximum 64 (one entry per loaded ship)");
        check.that(BoundedSweep.exceededBounds(sweepProbe).contains(expectedLoadedFinding),
                "the live sweep reports the exact controlled 65-entry loadedShips excess");
        // An accepted P3 command necessarily executes in P6 before any legal P8
        // departure. The later fence invalidates queued work, not that applied effect.
        Sim appliedDeparture = Sim.standard();
        appliedDeparture.declareShip(1L, 100L, 50L, 50L);
        activate(appliedDeparture, 1L);
        long departureIncarnation = openHelm(
                appliedDeparture, 60L, 600L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        appliedDeparture.commands.submit(throttle(
                appliedDeparture, 60L, departureIncarnation, 1L, 1L, 5L));
        Map<Phase, Runnable> departBeforeCommit = new EnumMap<>(Phase.class);
        departBeforeCommit.put(Phase.P8_COMMIT, () ->
                appliedDeparture.lifecycle.transition(appliedDeparture.engine, 1L,
                        LifecycleRegistry.State.MISSING, "departure after P6"));
        appliedDeparture.tick(departBeforeCommit, null);
        check.equal(appliedDeparture.state.read(
                        appliedDeparture.engine, "ship:1", "throttle", -1L), 5L,
                "the accepted command has already applied before the P8 departure");
        check.equal(appliedDeparture.acksForLastTick().size(), 1,
                "the command receives exactly one acknowledgement across the later fence");
        check.equal(appliedDeparture.acksForLastTick().get(0).outcome(), "APPLIED",
                "a P8 departure preserves APPLIED for the already-executed P6 command");

        // A deliberately duplicated accepted list exercises acknowledgement
        // deduplication as defence-in-depth rather than as an unreachable claim.
        Sim duplicateAck = Sim.standard();
        duplicateAck.declareShip(1L, 100L, 50L, 50L);
        activate(duplicateAck, 1L);
        long duplicateIncarnation = openHelm(
                duplicateAck, 61L, 610L, 1L, CommandPipeline.CommandKind.SET_THROTTLE);
        duplicateAck.commands.submit(throttle(
                duplicateAck, 61L, duplicateIncarnation, 1L, 1L, 3L));
        long duplicateRefusalsBefore = duplicateAck.duplicateAcksRefused;
        Map<Phase, Runnable> duplicateAfterP3 = new EnumMap<>(Phase.class);
        duplicateAfterP3.put(Phase.P3_INGEST_COMMANDS, () -> {
            CommandPipeline.Command command = duplicateAck.lastCommands.accepted().get(0);
            duplicateAck.lastCommands = new CommandPipeline.Outcome(
                    List.of(command, command), duplicateAck.lastCommands.rejected());
        });
        duplicateAck.tick(null, duplicateAfterP3);
        check.equal(duplicateAck.acksForLastTick().size(), 1,
                "duplicate accepted commands produce one acknowledgement queue entry");
        check.equal(duplicateAck.duplicateAcksRefused - duplicateRefusalsBefore, 1L,
                "the duplicate acknowledgement is refused exactly once");
        check.equal(duplicateAck.engine.trace().countInTick(
                        duplicateAck.engine.tick(), "ACK_DUPLICATE_REFUSED"), 1L,
                "the positive duplicate control emits one refusal trace");

        // A real hit staged in P7 but fenced before P8 commits nothing and writes
        // no outcome history.
        Sim rejectedHit = Sim.standard();
        rejectedHit.declareShip(1L, 100L, 0L, 0L);
        activate(rejectedHit, 1L);
        long rejectedHullBefore = rejectedHit.state.read(
                rejectedHit.engine, "hull:1", "hullFore", -1L);
        long lifecyclePlanRejectionsBefore = rejectedHit.state.planRejections(
                AuthoritativeState.PlanReject.LIFECYCLE_CHANGED);
        rejectedHit.queueHit(new Sim.Hit("departing-hit", 1L, "fore", 10L));
        Map<Phase, Runnable> rejectHitBeforeP8 = new EnumMap<>(Phase.class);
        rejectHitBeforeP8.put(Phase.P8_COMMIT, () ->
                rejectedHit.lifecycle.transition(rejectedHit.engine, 1L,
                        LifecycleRegistry.State.MISSING, "fence staged hit"));
        rejectedHit.tick(rejectHitBeforeP8, null);
        check.equal(rejectedHit.lastCommittedPlans.size(), 0,
                "a real staged hit commits no plan after its ship departs");
        check.equal(rejectedHit.state.read(
                        rejectedHit.engine, "hull:1", "hullFore", -1L), rejectedHullBefore,
                "the rejected staged hit leaves hull unchanged");
        check.equal(rejectedHit.state.planRejections(
                        AuthoritativeState.PlanReject.LIFECYCLE_CHANGED)
                        - lifecyclePlanRejectionsBefore, 1L,
                "the departing hit is rejected exactly LIFECYCLE_CHANGED");
        check.equal(rejectedHit.journal.entriesForShip(1L).stream().filter(entry ->
                        entry.causeKind().equals("weapon-hit")
                                || entry.causeKind().equals("penetration")).count(), 0L,
                "the rejected hit writes zero weapon-hit and penetration entries");
        check.that(rejectedHit.engine.trace().count("OUTCOME_NOT_JOURNALLED") > 0,
                "the missing hit journal entry has explicit plan-not-committed provenance");

        // Epoch and lifecycle plan guards are independently reachable.
        Sim epochPlan = Sim.standard();
        epochPlan.declareShip(1L, 100L, 0L, 0L);
        activate(epochPlan, 1L);
        long epochHullBefore = epochPlan.state.read(
                epochPlan.engine, "hull:1", "hullFore", -1L);
        long epochPlanRejectionsBefore = epochPlan.state.planRejections(
                AuthoritativeState.PlanReject.EPOCH_CHANGED);
        epochPlan.queueHit(new Sim.Hit("epoch-hit", 1L, "fore", 10L));
        Map<Phase, Runnable> moveEpochBeforeP8 = new EnumMap<>(Phase.class);
        moveEpochBeforeP8.put(Phase.P8_COMMIT, () -> {
            epochPlan.lifecycle.transition(epochPlan.engine, 1L,
                    LifecycleRegistry.State.RECONCILING, "epoch-only guard");
            epochPlan.lifecycle.transition(epochPlan.engine, 1L,
                    LifecycleRegistry.State.ACTIVE, "epoch-only guard restored");
        });
        epochPlan.tick(moveEpochBeforeP8, null);
        check.equal(epochPlan.state.planRejections(AuthoritativeState.PlanReject.EPOCH_CHANGED)
                        - epochPlanRejectionsBefore, 1L,
                "an ACTIVE ship with a changed epoch rejects the staged hit exactly EPOCH_CHANGED");
        check.equal(epochPlan.lastCommittedPlans.size(), 0,
                "the epoch-rejected hit commits zero plans");
        check.equal(epochPlan.state.read(
                        epochPlan.engine, "hull:1", "hullFore", -1L), epochHullBefore,
                "the epoch-rejected hit leaves hull unchanged");
        check.equal(epochPlan.journal.entriesForShip(1L).stream().filter(entry ->
                        entry.causeKind().equals("weapon-hit")
                                || entry.causeKind().equals("penetration")).count(), 0L,
                "the epoch-rejected hit writes no false outcome entries");

        Sim lifecyclePlan = Sim.standard();
        lifecyclePlan.declareShip(1L, 100L, 0L, 0L);
        activate(lifecyclePlan, 1L);
        long futurePlanEpoch = lifecyclePlan.lifecycle.epoch(1L) + 1L;
        long futureHullBefore = lifecyclePlan.state.read(
                lifecyclePlan.engine, "hull:1", "hullFore", -1L);
        long futureLifecycleRejectionsBefore = lifecyclePlan.state.planRejections(
                AuthoritativeState.PlanReject.LIFECYCLE_CHANGED);
        Map<Phase, Runnable> futurePlanBefore = new EnumMap<>(Phase.class);
        futurePlanBefore.put(Phase.P7_RESOLVE_INTERACTIONS, () ->
                lifecyclePlan.state.stagePlan(lifecyclePlan.engine,
                        new AuthoritativeState.Plan("future-lifecycle", 1L, futurePlanEpoch,
                                "future fixture", List.of(new AuthoritativeState.Intent(
                                        "hull:1", "hullFore", 7L)))));
        futurePlanBefore.put(Phase.P8_COMMIT, () ->
                lifecyclePlan.lifecycle.transition(lifecyclePlan.engine, 1L,
                        LifecycleRegistry.State.MISSING, "epoch matches but lifecycle does not"));
        lifecyclePlan.tick(futurePlanBefore, null);
        check.equal(lifecyclePlan.state.planRejections(
                        AuthoritativeState.PlanReject.LIFECYCLE_CHANGED)
                        - futureLifecycleRejectionsBefore, 1L,
                "a future-epoch plan whose epoch now matches is rejected exactly LIFECYCLE_CHANGED");
        check.equal(lifecyclePlan.lastCommittedPlans.size(), 0,
                "the lifecycle-rejected future plan commits nothing");
        check.equal(lifecyclePlan.state.read(
                        lifecyclePlan.engine, "hull:1", "hullFore", -1L), futureHullBefore,
                "the lifecycle-rejected future plan leaves hull unchanged");

        // J-01. The admission cursor must rotate over session identity, not over
        // a position in the ready set, because that set changes between polls:
        // a session leaves it as its last envelope drains and rejoins it when
        // the transport delivers again. Revision 6 held an ordinal, and two
        // sessions churning either side of a third selected the same two
        // forever. Sixteen admissions is one whole validation budget, so a
        // victim unserved here is a victim starved for the tick.
        Sim churn = Sim.standard();
        churn.declareShip(1L, 100L, 50L, 50L);
        activate(churn, 1L);
        CommandPipeline.Session decoyLow =
                churn.commands.openSession(1L, 1L, CommandPipeline.ActorKind.PLAYER, Set.of(1L));
        CommandPipeline.Session victim =
                churn.commands.openSession(50L, 50L, CommandPipeline.ActorKind.PLAYER, Set.of(1L));
        CommandPipeline.Session decoyHigh =
                churn.commands.openSession(100L, 100L, CommandPipeline.ActorKind.PLAYER, Set.of(1L));
        for (long actorId : new long[] {1L, 50L, 100L}) {
            churn.commands.grant(actorId, CommandPipeline.CommandKind.SET_THROTTLE.name());
            churn.commands.grant(actorId, CommandPipeline.CommandKind.REQUEST_TARGET_LOCK.name());
        }
        churn.commands.claimLease(1L, "helm", victim.sessionId(), victim.incarnation());
        churn.commands.submit(new CommandPipeline.Envelope(victim.sessionId(), victim.incarnation(),
                1L, CommandPipeline.CommandKind.SET_THROTTLE, 1L, "helm", 0L, Map.of("throttle", 7L)));
        long decoyLowSequence = 1L;
        long decoyHighSequence = 1L;
        for (int cycle = 0; cycle < 8; cycle++) {
            churn.commands.submit(new CommandPipeline.Envelope(decoyLow.sessionId(),
                    decoyLow.incarnation(), decoyLowSequence++,
                    CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "helm", 0L, Map.of()));
            churn.commands.submit(new CommandPipeline.Envelope(decoyHigh.sessionId(),
                    decoyHigh.incarnation(), decoyHighSequence++,
                    CommandPipeline.CommandKind.REQUEST_TARGET_LOCK, 1L, "helm", 0L, Map.of()));
        }
        long[] churnThrottle = {-1L};
        Map<Phase, Runnable> readThrottle = new EnumMap<>(Phase.class);
        readThrottle.put(Phase.P10_PERSIST_AND_PUBLISH, () ->
                churnThrottle[0] = churn.state.committedRead(churn.engine, "ship:1", "throttle", -1L));
        churn.tick(null, readThrottle);
        check.equal(churnThrottle[0], 7L,
                "three sessions queued together all drain within one validation budget");

        // The discriminating case. Within a single tick the ready set only ever
        // shrinks, so an ordinal cursor looks fair and the fixture above passes
        // either way — it witnesses demand, it does not prove the rule. The rule
        // is only load-bearing when the set *changes* between selections, which
        // is what happens when the transport delivers mid-drain: submit is
        // deliberately not phase-guarded. So drive the rule directly over the
        // churn sequence that starved a session in revision 6.
        // Shape one: two sessions churn either side of a session that never
        // leaves. This is what starved a session under revision 6's ordinal.
        CommandPipeline churnRule = new CommandPipeline(8, 8, 16, 16);
        int churnVictimServed = 0;
        List<Long> churnSelections = new ArrayList<>();
        for (int cycle = 0; cycle < 12; cycle++) {
            long a = churnRule.nextFairSession(new java.util.TreeSet<>(List.of(1L, 50L)));
            long b = churnRule.nextFairSession(new java.util.TreeSet<>(List.of(50L, 100L)));
            churnSelections.add(a);
            churnSelections.add(b);
            churnVictimServed += (a == 50L ? 1 : 0) + (b == 50L ? 1 : 0);
        }
        check.that(churnVictimServed >= 6,
                "a session queued throughout is admitted repeatedly while two others churn either "
                        + "side of it, rather than once or never: served " + churnVictimServed
                        + " of 24 selections, and an ordinal cursor served it 0 times");

        // Shape two: an unbounded stream of ever-higher session ids. A rule that
        // only rotates forward from the last served id climbs and never comes
        // back, so the persistent low id is served once and then starved.
        CommandPipeline climbRule = new CommandPipeline(8, 8, 16, 16);
        int climbVictimServed = 0;
        long arriving = 100L;
        for (int step = 0; step < 40; step++) {
            long selected = climbRule.nextFairSession(
                    new java.util.TreeSet<>(List.of(1L, arriving++)));
            climbVictimServed += selected == 1L ? 1 : 0;
        }
        check.that(climbVictimServed >= 15,
                "and a session queued throughout is still admitted against an unbounded stream of "
                        + "ever-higher session ids: served " + climbVictimServed + " of 40 "
                        + "selections. A forward-only identity cursor served it once and then "
                        + "never again, because it wraps only when nothing ready is greater");

        // J-02. The observer admission cap is only a bound if every allocation
        // path honours it. A resync baseline for an id that never subscribed
        // allocated a queue and a scope entry, so the cap on subscribe could be
        // walked straight around.
        Sim snapshots = Sim.standard();
        snapshots.declareShip(1L, 100L, 50L, 50L);
        activate(snapshots, 1L);
        boolean subscribedSnapshot = snapshots.replication.beginSnapshot(snapshots.engine, 4242L);
        int refusedSnapshots = 0;
        for (long observerId = 9000L; observerId < 9000L + snapshots.config.maxObservers() + 40L;
                observerId++) {
            if (!snapshots.replication.beginSnapshot(snapshots.engine, observerId)) {
                refusedSnapshots++;
            }
        }
        check.that(!subscribedSnapshot && refusedSnapshots == snapshots.config.maxObservers() + 40,
                "a resync baseline is refused for an observer that never subscribed, so the "
                        + "admission cap cannot be walked around by asking for a snapshot instead");
        check.that(BoundedSweep.exceededBounds(snapshots).isEmpty(),
                "and no resync queue or scope entry is allocated for a refused snapshot: "
                        + BoundedSweep.exceededBounds(snapshots));

        return new Result("revision-six-regressions",
                "ADR-0002 revision 6 targeted regression and mutation witnesses",
                check.passed(), traceCarrier.engine.trace().render());
    }
}
