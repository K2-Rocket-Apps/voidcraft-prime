package dev.voidcraft.bootstrap.sensor;

import dev.voidcraft.adapter.fabric.sensor.ScienceReportSend;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import dev.voidcraft.replication.sensor.ScienceReportCadence;
import dev.voidcraft.replication.sensor.TacticalPictures;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Composition-root P9 bridge from the sensor knowledge ledger to the real Fabric play channel.
 *
 * <p>Issue #35's own reopen named this the whole outstanding gap: {@code ScienceProjector} and
 * {@code ContactProjector} were built and unit-tested, but nothing called either of them in
 * production. This is that caller. It mirrors {@code DecompressionReplicationHook}'s composition-root
 * shape but needs none of that hook's per-ship fan-out coordinator: a knowledge holder is already
 * resolved one-to-one with an observer by {@link KnowledgeLedger#all()}, so the only bandwidth
 * discipline this needs is "do not resend a report that has not changed" — which, since Issue #162
 * measured the report going out whole on every tick because contact ages change every tick, is
 * {@link ScienceReportCadence}: an equality check behind an interval gate and a drift gate.
 *
 * <p>Every field in the report is something the receiving observer already holds: the base contact
 * set comes from {@code ContactProjector}, which enforces {@code DisclosureMatrix} the same way the
 * pre-existing Issue #34 pipeline always has; the scan-progress band comes from
 * {@code ScienceProjector} and carries nothing beyond the tier and confidence already on the contact;
 * and the solution summary is computed only for the observer who actually holds the standing
 * designation it describes, by resolving it through {@link TargetSolutionService} exactly as
 * {@code TargetSelectionHandler} and {@code KnowledgeLockQualityProvider} already do — a third
 * legitimate call site for a deliberately cheap, recompute-don't-cache function, not a duplicate of
 * either.
 *
 * <p>Issue #36 adds the observer's own locks and their own suite's interference band on the same
 * terms. The locks come from {@link LockProjector}, which drops every field of a server-side lock
 * that names the target; the band is what {@code InterferenceBand} allows a jammed crew to be told
 * about their own hardware, and never a strength. Both are read per observer, so one seat is never
 * published another's.
 *
 * <p>Issue #156 adds how the observer's own hull's point-defense array is set — a count of mounts per
 * mode — and gates it on the seat's grants rather than only its ship: it is published to a seat that
 * holds the {@code WEAPONS} command domain, which is the domain the mode-change command itself
 * requires, so what a seat may read is what it may ask for. The array is not even read for a seat
 * that lacks the domain, and the count is keyed by that observer's own ship.
 */
public final class ScienceReplicationHook {

    private final MinecraftServer server;
    private final KnowledgeLedger knowledge;
    private final TargetDesignationRegistry designations;
    private final TargetSolutionService solutions;
    private final Function<ShipKey, Optional<SensorCapability>> suites;
    private final ContactProjector contactProjector;
    private final ScienceProjector scienceProjector;
    private final LockProjector lockProjector;
    private final Optional<LockRegistry> locks;
    private final ToIntFunction<ShipKey> interference;
    private final Function<ShipKey, PointDefenseModeCounts> pointDefense;
    private final int analysisFreshTicks;
    private final ScienceReportCadence cadence = new ScienceReportCadence();
    private Map<ShipKey, TacticalPictureProjection> tacticalPictures = Map.of();
    /** Which observers are server seats, whose reports reach no player; none until the root says. */
    private java.util.function.Predicate<dev.voidcraft.model.sensor.ObserverId> serverSeat = observer -> false;
    private dev.voidcraft.bootstrap.computer.SeatProjections lumen;
    private java.util.function.Predicate<dev.voidcraft.model.sensor.ObserverId> lumenSeat = id -> false;

    /**
     * What a seat that stood up is sent last: no contacts, no progress, no solution, no locks, no
     * interference and no point-defense readout — the report of a seat that holds no picture, on the
     * same channel, in the same format, so no new field crosses the wire.
     */
    static final ScienceProjection VACANT = new ScienceProjection(
            KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(), InterferenceBand.NONE,
            Optional.empty());

    /**
     * The Issue #35 shape, for a composition root that has no lock registry to hand yet. It
     * publishes no locks and no interference rather than guessing at either, and exists so the
     * wiring Issue #36's composition-root task replaces still compiles until it does.
     *
     * @param server the live server, used only to resolve an observer's actor to an online player
     * @param knowledge the authoritative knowledge ledger
     * @param designations what each seat currently has designated
     * @param solutions how a designation becomes a solution
     * @param suites how a ship's current sensor envelope is resolved
     * @param contactProjector how authoritative knowledge becomes a disclosed contact set
     * @param scienceProjector how authoritative knowledge becomes scan progress and solution summaries
     * @param analysisFreshTicks how long an analysis stays fresh enough to aim with, positive
     */
    public ScienceReplicationHook(
            MinecraftServer server,
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ContactProjector contactProjector,
            ScienceProjector scienceProjector,
            int analysisFreshTicks) {
        this(server, knowledge, designations, solutions, suites, contactProjector, scienceProjector,
                analysisFreshTicks, new LockProjector(), Optional.empty(), ship -> 0);
    }

    /**
     * The Issue #36 shape, for a composition root that has no point-defense system to hand. It
     * publishes no point-defense section rather than guessing at one.
     *
     * @param server the live server, used only to resolve an observer's actor to an online player
     * @param knowledge the authoritative knowledge ledger
     * @param designations what each seat currently has designated
     * @param solutions how a designation becomes a solution
     * @param suites how a ship's current sensor envelope is resolved
     * @param contactProjector how authoritative knowledge becomes a disclosed contact set
     * @param scienceProjector how authoritative knowledge becomes scan progress and solution summaries
     * @param analysisFreshTicks how long an analysis stays fresh enough to aim with, positive
     * @param lockProjector how an authoritative lock becomes the view its own seat may be shown
     * @param locks the authoritative lock registry, empty where no lock system is installed
     * @param interference how hard a ship's own sensor suite is being interfered with, in permille
     *     from 0 to 1000; a value outside that range is a contract violation and is refused rather
     *     than clamped
     */
    public ScienceReplicationHook(
            MinecraftServer server,
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ContactProjector contactProjector,
            ScienceProjector scienceProjector,
            int analysisFreshTicks,
            LockProjector lockProjector,
            Optional<LockRegistry> locks,
            ToIntFunction<ShipKey> interference) {
        this(server, knowledge, designations, solutions, suites, contactProjector, scienceProjector,
                analysisFreshTicks, lockProjector, locks, interference,
                ship -> PointDefenseModeCounts.NONE);
    }

    /**
     * @param server the live server, used only to resolve an observer's actor to an online player
     * @param knowledge the authoritative knowledge ledger
     * @param designations what each seat currently has designated
     * @param solutions how a designation becomes a solution
     * @param suites how a ship's current sensor envelope is resolved
     * @param contactProjector how authoritative knowledge becomes a disclosed contact set
     * @param scienceProjector how authoritative knowledge becomes scan progress and solution summaries
     * @param analysisFreshTicks how long an analysis stays fresh enough to aim with, positive
     * @param lockProjector how an authoritative lock becomes the view its own seat may be shown
     * @param locks the authoritative lock registry, empty where no lock system is installed
     * @param interference how hard a ship's own sensor suite is being interfered with, in permille
     *     from 0 to 1000; a value outside that range is a contract violation and is refused rather
     *     than clamped
     * @param pointDefense how a ship's point-defense array is set, read straight from committed
     *     component state; consulted only for a seat entitled to it
     */
    public ScienceReplicationHook(
            MinecraftServer server,
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ContactProjector contactProjector,
            ScienceProjector scienceProjector,
            int analysisFreshTicks,
            LockProjector lockProjector,
            Optional<LockRegistry> locks,
            ToIntFunction<ShipKey> interference,
            Function<ShipKey, PointDefenseModeCounts> pointDefense) {
        this.server = Objects.requireNonNull(server, "server");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.suites = Objects.requireNonNull(suites, "suites");
        this.contactProjector = Objects.requireNonNull(contactProjector, "contactProjector");
        this.scienceProjector = Objects.requireNonNull(scienceProjector, "scienceProjector");
        this.lockProjector = Objects.requireNonNull(lockProjector, "lockProjector");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.interference = Objects.requireNonNull(interference, "interference");
        this.pointDefense = Objects.requireNonNull(pointDefense, "pointDefense");
        if (analysisFreshTicks <= 0) {
            throw new IllegalArgumentException(
                    "analysisFreshTicks must be positive, got " + analysisFreshTicks);
        }
        this.analysisFreshTicks = analysisFreshTicks;
    }

    /**
     * Tells the hook which observers are server seats (task #53). Such a seat has no body and no screen, so
     * its report is built, for the main viewscreen's picture, and delivered to nobody. ENGAGE ALL's seats
     * and a course kept for a pilot who left act in that player's name: delivered by actor, as every other
     * report is, their pictures reached the player's own console between theirs, and every line on it
     * flickered between the two.
     *
     * @param serverSeat whether an observer is a server seat
     * @return this hook
     */
    /**
     * ADR-0134: the contact shells sent beside the reports, and how a ship is mapped to the hull whose shape it wears.
     *
     * @param service every hull's shell, scanned on demand
     * @param replicator which shells each observer is owed, and when
     * @param shapeOf for an observer and the ship behind one of its contacts, the hull whose shape that contact wears:
     *     itself for a hull, the launcher for one of that observer's decoys, empty for a decoy whose projection has
     *     gone
     */
    public record Silhouettes(
            dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService service,
            dev.voidcraft.replication.sensor.HullSilhouetteReplicator replicator,
            java.util.function.BiFunction<dev.voidcraft.model.sensor.ObserverId, ShipKey, Optional<ShipKey>> shapeOf) {

        public Silhouettes {
            Objects.requireNonNull(service, "service");
            Objects.requireNonNull(replicator, "replicator");
            Objects.requireNonNull(shapeOf, "shapeOf");
        }
    }

    private Optional<Silhouettes> silhouettes = Optional.empty();
    private dev.voidcraft.replication.sensor.SubsystemMapReplicator maps;
    private dev.voidcraft.replication.sensor.TacticalWireReplicator wires;

    public void useTacticalWiring(dev.voidcraft.domain.sensor.DiscoveredSubsystems scans,
            dev.voidcraft.domain.power.PowerNetworkSystem power) {
        wires = new dev.voidcraft.replication.sensor.TacticalWireReplicator(scans, power);
    }


    public void useSubsystemMaps(dev.voidcraft.domain.sensor.DiscoveredSubsystems scans) {
        maps = new dev.voidcraft.replication.sensor.SubsystemMapReplicator(scans);
    }

    /**
     * Hands each player seat's own sensor picture to the ship computer's tap as it is built (ADR-0136 D5).
     *
     * @param tap the computer's per-seat record
     */
    public void useLumen(dev.voidcraft.bootstrap.computer.SeatProjections tap) {
        this.lumen = java.util.Objects.requireNonNull(tap, "tap");
    }

    /**
     * Sends contact shells (ADR-0134) beside the reports from now on.
     *
     * @param silhouettes the shell service, its replication and the decoy mapping
     * @return this hook
     */
    public ScienceReplicationHook useSilhouettes(Silhouettes silhouettes) {
        this.silhouettes = Optional.of(Objects.requireNonNull(silhouettes, "silhouettes"));
        return this;
    }

    /**
     * Which server seats are ship computers' (ADR-0141 D5), whose pictures the computer's tap keeps although no screen
     * is sent them.
     *
     * @param seats true for a ship computer's seat
     * @return this hook
     */
    public ScienceReplicationHook useLumenSeats(
            java.util.function.Predicate<dev.voidcraft.model.sensor.ObserverId> seats) {
        this.lumenSeat = Objects.requireNonNull(seats, "seats");
        return this;
    }

    public ScienceReplicationHook useServerSeats(
            java.util.function.Predicate<dev.voidcraft.model.sensor.ObserverId> serverSeat) {
        this.serverSeat = Objects.requireNonNull(serverSeat, "serverSeat");
        return this;
    }

    /**
     * Build every observer's current report and deliver only the ones that are due.
     *
     * @param now the publishing tick
     * @return the actor ids a report was queued for this tick
     */
    public Set<Long> publish(TickStamp now) {
        Objects.requireNonNull(now, "now");
        Map<Long, ServerPlayer> online = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            online.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        Set<Long> active = new LinkedHashSet<>();
        Set<Long> sentTo = new LinkedHashSet<>();
        List<ObserverContext> contexts = new ArrayList<>();
        Map<ObserverContext, ScienceProjection> built = new LinkedHashMap<>();
        silhouettes.ifPresent(shells -> shells.service().tick(now));
        Set<dev.voidcraft.model.sensor.ObserverId> shellSeats = new java.util.HashSet<>();
        List<ShellSeat> shellSeatsDue = new ArrayList<>();
        for (ObserverKnowledge observerKnowledge : knowledge.all()) {
            long actorId = observerKnowledge.context().actor().value();
            // A server seat has no screen: built for the viewscreen's picture below, sent to no one, and not
            // what keeps its actor's own report alive, so a player who stands up is told so even while a
            // seat in their name fights on.
            boolean screen = !serverSeat.test(observerKnowledge.context().id());
            if (screen) {
                active.add(actorId);
            }
            ScienceProjection report = reportOf(
                    contactProjector, scienceProjector, lockProjector, solutions, designations,
                    locks, suites, interference, pointDefense, observerKnowledge, now,
                    analysisFreshTicks);
            contexts.add(observerKnowledge.context());
            built.put(observerKnowledge.context(), report);
            if (!screen) {
                if (lumen != null && lumenSeat.test(observerKnowledge.context().id())) {
                    // ADR-0141 D5: a ship computer's own seat has no screen either, but its picture is what her
                    // computer reads and names contacts by.
                    lumen.science(observerKnowledge.context().id().value(), report);
                }
                continue;
            }
            if (lumen != null) {
                // ADR-0136 D5: the seat's own picture, as built for it; the cadence below is bandwidth, not disclosure.
                lumen.science(observerKnowledge.context().id().value(), report);
            }
            ServerPlayer player = online.get(actorId);
            if (cadence.due(actorId, report, now.tick()) && player != null
                    && ScienceReportSend.report(player, report)) {
                cadence.sent(actorId, report, now.tick());
                var reportingSeat = observerKnowledge.context().id();
                if (maps != null) {
                    maps.reported(reportingSeat, report);
                }
                if (wires != null) {
                    wires.reported(reportingSeat, report);
                }
                sentTo.add(actorId);
            }
            if (silhouettes.isPresent() && player != null) {
                shellSeats.add(observerKnowledge.context().id());
                shellSeatsDue.add(new ShellSeat(actorId, observerKnowledge, report, player));
            }
        }
        silhouettes.ifPresent(shells -> shells.replicator().retain(shellSeats));
        // Never in a tick the actor was sent a report, by any of their observers: each channel fits ADR-0003's per-tick
        // ceiling on its own, and a report and a shell together might not. The replicator is asked only for actors sent
        // nothing else this tick, because what it returns it records as sent.
        if (maps != null) {
            maps.retain(shellSeats);
            if (wires != null) {
                wires.retain(shellSeats);
            }
        }
        if (silhouettes.isPresent()) {
            var geometry = silhouettes.orElseThrow();
            for (ShellSeat seat : shellSeatsDue) {
                if (sentTo.contains(seat.actor())) {
                    continue;
                }
                var due = shellsDue(geometry, seat.knowledge(), seat.report(), now);
                for (var shell : due) {
                    dev.voidcraft.adapter.fabric.sensor.HullSilhouetteSend.send(seat.player(), shell);
                }
                if (maps != null && due.isEmpty()) {
                    var observer = seat.knowledge().context().id();
                    maps.due(seat.knowledge(), seat.report(), geometry.service(),
                            ship -> geometry.shapeOf().apply(observer, ship), now).ifPresent(page -> {
                                if (dev.voidcraft.adapter.fabric.sensor.SubsystemMapPacket.send(seat.player(), page)) {
                                    sentTo.add(seat.actor());
                                }
                            });
                    if (wires != null && !sentTo.contains(seat.actor()) && maps.available(observer, now)) {
                        wires.due(seat.knowledge(), seat.report(), geometry.service(),
                                ship -> geometry.shapeOf().apply(observer, ship)).ifPresent(page -> {
                                    if (dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.send(
                                            seat.player(), page)) {
                                        maps.sentWires(observer, now);
                                        sentTo.add(seat.actor());
                                    }
                                });
                    }
                }
            }
        }
        notifyRetired(cadence, active, online::get, ScienceReportSend::report);
        // ADR-0066: each ship's screens show its Tactical seat's own report, the one just built, so
        // the console and the screens are the same picture under the same tokens by construction.
        Map<ShipKey, ObserverContext> sources = TacticalPictures.sources(contexts);
        tacticalPictures = Map.copyOf(TacticalPictures.pictures(sources.keySet(), sources, built::get));
        return Set.copyOf(sentTo);
    }

    /** One screen seat a shell may be sent to after the reports went out. */
    private record ShellSeat(long actor, ObserverKnowledge knowledge, ScienceProjection report, ServerPlayer player) {
    }

    private static List<dev.voidcraft.contract.sensor.HullSilhouetteProjection> shellsDue(Silhouettes shells,
            ObserverKnowledge observerKnowledge, ScienceProjection report, TickStamp now) {
        dev.voidcraft.model.sensor.ObserverId observer = observerKnowledge.context().id();
        return shells.replicator().due(observerKnowledge, report, ship -> shells.shapeOf().apply(observer, ship), now);
    }

    /**
     * The picture each ship's main viewscreens show, as of the last {@link #publish}: its Tactical
     * seat's report, stripped of the point-defense readout. Ships with no Tactical seat are absent.
     *
     * @return the pictures by ship
     */
    public Map<ShipKey, TacticalPictureProjection> tacticalPictures() {
        return tacticalPictures;
    }

    /**
     * Tells every seat that stood up since the last publish that it holds no picture any more.
     *
     * <p>A seat that stood up is no longer an observer, so the loop above never reaches it; without one
     * last {@link #VACANT} report its client keeps drawing the picture it had when it stood (Issue
     * #164). The cadence names exactly the actors it had sent a report to and that are no longer
     * active, and forgets them, so each is told once. An actor who stood up and sat down again in the
     * same tick is still active and is not told. A player who is not online is skipped; a report is
     * only ever sent to the actor it describes.
     *
     * @param cadence the publish cadence, which remembers who was sent what
     * @param active the actors holding knowledge this tick
     * @param online the online player for an actor id, or null
     * @param send how a report reaches a player
     * @param <P> the player type
     * @return the actors that were sent the vacant report
     */
    static <P> Set<Long> notifyRetired(
            ScienceReportCadence cadence,
            Set<Long> active,
            Function<Long, P> online,
            BiPredicate<P, ScienceProjection> send) {
        Set<Long> told = new LinkedHashSet<>();
        for (long retired : cadence.retain(active)) {
            P player = online.apply(retired);
            if (player != null && send.test(player, VACANT)) {
                told.add(retired);
            }
        }
        return Set.copyOf(told);
    }

    /**
     * The whole per-observer computation, with no dependency on a live server. Package-visible so a
     * unit test can exercise its correctness directly, the way {@code DecompressionReplicationHook}
     * exposes {@code merge} for the same reason.
     */
    static ScienceProjection reportOf(
            ContactProjector contactProjector,
            ScienceProjector scienceProjector,
            LockProjector lockProjector,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations,
            Optional<LockRegistry> locks,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ToIntFunction<ShipKey> interference,
            Function<ShipKey, PointDefenseModeCounts> pointDefense,
            ObserverKnowledge observerKnowledge,
            TickStamp now,
            int analysisFreshTicks) {
        ObserverContext context = observerKnowledge.context();
        KnowledgeProjection knowledgeProjection = contactProjector.project(observerKnowledge, now);
        Optional<SensorCapability> suite = suites.apply(context.ship());
        List<ScanProgressProjection> progress = scienceProjector.progress(observerKnowledge, suite);
        Optional<TargetSolutionProjection> solution = solutionOf(
                scienceProjector, solutions, designations, context, now, analysisFreshTicks);
        List<LockProjection> ownLocks = locks
                .map(registry -> lockProjector.project(registry, context.id()))
                .orElseGet(List::of);
        InterferenceBand band = lockProjector.bandOf(interference.applyAsInt(context.ship()));
        return new ScienceProjection(
                knowledgeProjection, progress, solution, ownLocks, band,
                pointDefenseOf(pointDefense, context));
    }

    /**
     * How this seat's own hull's array is set, when the seat may command it.
     *
     * <p>Gated on the {@code WEAPONS} grant — the domain {@code pointdefense.set_mode} itself
     * requires — so what a seat may read is what it may ask for, and checked before the array is
     * read at all, so a seat with no entitlement costs nothing here. Keyed by the observer's own
     * ship and never another's: a report that named an enemy hull's array would be a disclosure this
     * class has no business making.
     */
    private static Optional<PointDefenseProjection> pointDefenseOf(
            Function<ShipKey, PointDefenseModeCounts> pointDefense, ObserverContext context) {
        if (!context.grants().contains(CommandDomain.WEAPONS)) {
            return Optional.empty();
        }
        return PointDefenseProjection.from(pointDefense.apply(context.ship()));
    }

    private static Optional<TargetSolutionProjection> solutionOf(
            ScienceProjector scienceProjector,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations,
            ObserverContext context,
            TickStamp now,
            int analysisFreshTicks) {
        Optional<TargetDesignation> designation = designations.of(context.id());
        if (designation.isEmpty()) {
            return Optional.empty();
        }
        TargetSelection selection = solutions.solve(context, designation.get(), now);
        if (!selection.resolved()) {
            return Optional.empty();
        }
        return Optional.of(
                scienceProjector.solution(selection.solution().orElseThrow(), analysisFreshTicks,
                        designation.get().aim()));
    }
}
