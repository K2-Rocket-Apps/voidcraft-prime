package dev.voidcraft.bootstrap.sensor;

import dev.voidcraft.adapter.fabric.sensor.ScienceReportSend;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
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
 * discipline this needs is "do not resend a report that has not changed," which {@link #shouldSend}
 * does with a plain equality check against the last one queued for that actor.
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
 */
public final class ScienceReplicationHook {

    private final MinecraftServer server;
    private final KnowledgeLedger knowledge;
    private final TargetDesignationRegistry designations;
    private final TargetSolutionService solutions;
    private final Function<ShipKey, Optional<SensorCapability>> suites;
    private final ContactProjector contactProjector;
    private final ScienceProjector scienceProjector;
    private final int analysisFreshTicks;
    private final Map<Long, ScienceProjection> lastSent = new LinkedHashMap<>();

    /**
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
        this.server = Objects.requireNonNull(server, "server");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.suites = Objects.requireNonNull(suites, "suites");
        this.contactProjector = Objects.requireNonNull(contactProjector, "contactProjector");
        this.scienceProjector = Objects.requireNonNull(scienceProjector, "scienceProjector");
        if (analysisFreshTicks <= 0) {
            throw new IllegalArgumentException(
                    "analysisFreshTicks must be positive, got " + analysisFreshTicks);
        }
        this.analysisFreshTicks = analysisFreshTicks;
    }

    /** Build every observer's current report and deliver only the ones that changed. */
    public void publish(TickStamp now) {
        Objects.requireNonNull(now, "now");
        Map<Long, ServerPlayer> online = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            online.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        Set<Long> active = new LinkedHashSet<>();
        for (ObserverKnowledge observerKnowledge : knowledge.all()) {
            long actorId = observerKnowledge.context().actor().value();
            active.add(actorId);
            ScienceProjection report = reportOf(
                    contactProjector, scienceProjector, solutions, designations, suites,
                    observerKnowledge, now, analysisFreshTicks);
            if (!shouldSend(lastSent, actorId, report)) {
                continue;
            }
            ServerPlayer player = online.get(actorId);
            if (player != null && ScienceReportSend.report(player, report)) {
                lastSent.put(actorId, report);
            }
        }
        lastSent.keySet().retainAll(active);
    }

    /**
     * The whole per-observer computation, with no dependency on a live server. Package-visible so a
     * unit test can exercise its correctness directly, the way {@code DecompressionReplicationHook}
     * exposes {@code merge} for the same reason.
     */
    static ScienceProjection reportOf(
            ContactProjector contactProjector,
            ScienceProjector scienceProjector,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ObserverKnowledge observerKnowledge,
            TickStamp now,
            int analysisFreshTicks) {
        KnowledgeProjection knowledgeProjection = contactProjector.project(observerKnowledge, now);
        Optional<SensorCapability> suite = suites.apply(observerKnowledge.context().ship());
        List<ScanProgressProjection> progress = scienceProjector.progress(observerKnowledge, suite);
        Optional<TargetSolutionProjection> solution = solutionOf(
                scienceProjector, solutions, designations, observerKnowledge.context(), now,
                analysisFreshTicks);
        return new ScienceProjection(knowledgeProjection, progress, solution);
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
                scienceProjector.solution(selection.solution().orElseThrow(), analysisFreshTicks));
    }

    static boolean shouldSend(Map<Long, ScienceProjection> lastSent, long actorId, ScienceProjection report) {
        return !report.equals(lastSent.get(actorId));
    }
}
