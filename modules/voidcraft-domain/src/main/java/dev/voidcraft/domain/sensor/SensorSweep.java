package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.EmissionMath;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.ObservationInput;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanProgression;
import dev.voidcraft.model.sensor.ScanReturn;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorContribution;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.sensor.SuiteAssessment;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The authoritative sensor sweep: the thing that turns installed hardware into contacts.
 *
 * <p>Issue #34 built the knowledge model and stopped deliberately at the edge of the sensor, with
 * {@code KnowledgeLedger.observe} as the ingress. This is the other side of that edge. It reads
 * the observing ship's own arrays, the geometry of what is around it, and — only when some seat
 * earned the depth to be told — the target's physical state; it reduces all of it through
 * {@code TruthReduction} and hands the ledger an {@code Observation}. It never writes an observer
 * projection and never touches a payload, so the confidentiality boundary is inherited rather than
 * restated.
 *
 * <p>Three properties are worth stating because each was a design decision rather than a
 * consequence.
 *
 * <p><b>The ship sweeps; the crew observes.</b> Arrays belong to a hull, so the geometry and the
 * signal are computed once per candidate and then turned into a tier once per seat. A Science
 * officer and a Helm officer on the same bridge get the same return and different disclosures,
 * which is the shape ADR-0031's role gating assumes. Computing per seat instead would multiply the
 * geometry by the crew and let two officers' contacts drift apart for no reason a player could see.
 *
 * <p><b>Depth is spent before it is read.</b> The deepest tier any seat earns decides how much of
 * the target's physical state is read at all, so a fleet nobody has analysed costs no registry
 * windows. That is a work budget and not a second permission check: the matrix still decides what
 * reaches whom, and a contributor that ignored the tier would be slower but equally safe.
 *
 * <p><b>Everything is bounded and round-robin.</b> Ships sweep {@link SensorSweepBudget#shipsPerTick}
 * at a time from a rotating cursor, each considers at most
 * {@link SensorSweepBudget#candidatesPerShip} hulls, and each line of sight is tested against at
 * most {@link SensorSweepBudget#occluderChecksPerCandidate} blockers. A server with more ships than
 * the budget sweeps them all more slowly rather than sweeping some of them never — measured
 * degradation rather than a cliff.
 */
public final class SensorSweep {

    private final KnowledgeLedger ledger;
    private final SensorSuiteIndex suites;
    private final SensorWorldView world;
    private final PhysicalTruthAssembler truth;
    private final ComponentTruthContributor components;
    private final DiscoveredSubsystems discovered;
    private final SpoofOverlay spoof;
    private final SensorEnvironment environment;
    private final SensorSweepBudget budget;
    private final ScanThresholds thresholds;
    private final EmissionTuning emissionTuning;
    private final SensorArrayRuntime runtime = new SensorArrayRuntime();

    private int shipCursor;

    /**
     * @param ledger the authoritative knowledge ledger this sweep feeds
     * @param suites how a ship's installed arrays are resolved
     * @param world where the observer is pointing and what is around it
     * @param truth how a candidate's physical state is assembled
     * @param components the component contributor, also asked for the subsystem mapping
     * @param discovered where deep scans record what they resolved
     * @param spoof the electronic-warfare overlay every return passes through
     * @param environment how the space between two hulls weakens a return
     * @param budget how much work one tick may do
     * @param thresholds the configured detection and depth floors
     * @param emissionTuning how loudly each activity makes a ship
     */
    public SensorSweep(
            KnowledgeLedger ledger,
            SensorSuiteIndex suites,
            SensorWorldView world,
            PhysicalTruthAssembler truth,
            ComponentTruthContributor components,
            DiscoveredSubsystems discovered,
            SpoofOverlay spoof,
            SensorEnvironment environment,
            SensorSweepBudget budget,
            ScanThresholds thresholds,
            EmissionTuning emissionTuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.suites = Objects.requireNonNull(suites, "suites");
        this.world = Objects.requireNonNull(world, "world");
        this.truth = Objects.requireNonNull(truth, "truth");
        this.components = Objects.requireNonNull(components, "components");
        this.discovered = Objects.requireNonNull(discovered, "discovered");
        this.spoof = Objects.requireNonNull(spoof, "spoof");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
        this.emissionTuning = Objects.requireNonNull(emissionTuning, "emissionTuning");
    }

    /** @return the live thermal and cadence state of the arrays this sweep drives */
    public SensorArrayRuntime runtime() {
        return runtime;
    }

    /**
     * Sweeps the ships that are due this tick.
     *
     * @param now the current tick
     * @return what the sweep did
     */
    public SensorSweepResult tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        List<ShipKey> crewed = crewedShips();
        if (crewed.isEmpty()) {
            return SensorSweepResult.IDLE;
        }
        Tally tally = new Tally();
        int sweeps = Math.min(budget.shipsPerTick(), crewed.size());
        for (int visited = 0; visited < sweeps; visited++) {
            ShipKey ship = crewed.get(Math.floorMod(shipCursor + visited, crewed.size()));
            sweepShip(ship, now, tally);
        }
        shipCursor = Math.floorMod(shipCursor + sweeps, crewed.size());
        return tally.toResult();
    }

    /**
     * Ships are visited in a stable order so the round-robin cursor means something. Sorting by key
     * rather than by ledger iteration order is what stops a crew member joining or leaving from
     * silently reshuffling whose turn it is to sweep.
     */
    private List<ShipKey> crewedShips() {
        List<ShipKey> ships = new ArrayList<>();
        for (ObserverKnowledge knowledge : ledger.all()) {
            ShipKey ship = knowledge.context().ship();
            if (!ships.contains(ship)) {
                ships.add(ship);
            }
        }
        ships.sort((left, right) -> Long.compare(left.value(), right.value()));
        return ships;
    }

    private void sweepShip(ShipKey ship, TickStamp now, Tally tally) {
        List<SensorContribution> contributions = suites.contributionsOf(ship, runtime);
        if (contributions.isEmpty()) {
            return;
        }
        Optional<SuiteAssessment> assessed = SensorSuiteMath.assess(contributions);
        List<SensorContribution> ready = readyArrays(contributions);
        advanceArrays(contributions, ready, assessed);
        if (assessed.isEmpty() || ready.isEmpty()) {
            return;
        }
        Optional<ShipFrame> frame = world.frameOf(ship);
        if (frame.isEmpty()) {
            return;
        }
        tally.shipsSwept++;
        tally.arraysSwept += ready.size();
        SuiteAssessment assessment = assessed.get();
        WorldPoint anchor = frame.get().toWorld(ModelPoint.ORIGIN);
        List<SensorCandidate> candidates = world.candidatesNear(
                ship, anchor, assessment.capability().rangeMetres(), budget.candidatesPerShip());
        List<ObserverKnowledge> crew = crewOf(ship);
        for (SensorCandidate candidate : candidates) {
            if (candidate.ship().equals(ship)) {
                continue;
            }
            tally.candidatesConsidered++;
            observeCandidate(ship, frame.get(), assessment, ready, candidate, candidates, crew, now, tally);
        }
    }

    private void observeCandidate(
            ShipKey ship,
            ShipFrame frame,
            SuiteAssessment assessment,
            List<SensorContribution> ready,
            SensorCandidate candidate,
            List<SensorCandidate> allCandidates,
            List<ObserverKnowledge> crew,
            TickStamp now,
            Tally tally) {
        int attenuation = environment.attenuationPermille(ship, candidate);
        int emission = EmissionMath.emissionPermille(candidate.emission(), emissionTuning);
        List<ArrayReturn> returns =
                arrayReturns(frame, ready, candidate, allCandidates, attenuation, emission, now);
        if (returns.isEmpty()) {
            return;
        }
        tally.returnsProduced++;
        Map<ObserverKnowledge, EarnedReturn> earned = new LinkedHashMap<>();
        ScanTier deepest = ScanTier.NONE;
        for (ObserverKnowledge knowledge : crew) {
            int heldTicks = knowledge.of(candidate.ship())
                    .map(ContactRecord::heldTicks)
                    .orElse(0);
            EarnedReturn best = bestFor(returns, heldTicks);
            if (best == null) {
                continue;
            }
            earned.put(knowledge, best);
            deepest = best.returned().tier().atLeast(deepest) ? best.returned().tier() : deepest;
        }
        if (earned.isEmpty()) {
            return;
        }
        ShipTruth assembled = truth.assemble(candidate, deepest);
        List<SubsystemIdentity> subsystems = deepest.atLeast(ScanTier.DEEP)
                ? components.subsystemsOf(candidate.ship())
                : List.of();
        earned.forEach((knowledge, best) -> applyObservation(
                knowledge, candidate, assembled, best, subsystems, now, tally));
    }

    /**
     * The deepest return this observer earns, from whichever array actually earns it.
     *
     * <p>Choosing by tier first and confidence second matters, and choosing by signal alone would
     * be wrong. A wide search dish can have the cleanest look at a hull and still be incapable of
     * an analysis; the narrow survey array beside it may return a weaker signal and be the only
     * instrument on the ship that can resolve a subsystem. Picking the strongest signal would let
     * the search dish's look earn a depth its own hardware can never produce, which is precisely
     * the "better sensor grants a tier" shortcut {@code ScanTier} exists to rule out.
     */
    private EarnedReturn bestFor(List<ArrayReturn> returns, int heldTicks) {
        EarnedReturn best = null;
        for (ArrayReturn candidate : returns) {
            Optional<ScanReturn> returned = ScanProgression.tierFor(
                    candidate.capability(), candidate.signalPermille(), heldTicks, thresholds);
            if (returned.isEmpty()) {
                continue;
            }
            EarnedReturn earned = new EarnedReturn(candidate, returned.get());
            if (best == null || deeperOrStronger(earned, best)) {
                best = earned;
            }
        }
        return best;
    }

    private static boolean deeperOrStronger(EarnedReturn left, EarnedReturn right) {
        if (left.returned().tier() != right.returned().tier()) {
            return left.returned().tier().atLeast(right.returned().tier());
        }
        return left.returned().signalPermille() > right.returned().signalPermille();
    }

    private void applyObservation(
            ObserverKnowledge knowledge,
            SensorCandidate candidate,
            ShipTruth assembled,
            EarnedReturn best,
            List<SubsystemIdentity> subsystems,
            TickStamp now,
            Tally tally) {
        ScanReturn returned = best.returned();
        ContactEstimate estimate =
                estimateOf(candidate, best.array().rangeMetres(), returned.confidence());
        ObservationGeometry geometry = new ObservationGeometry(
                best.array().rangeMetres(), best.array().bearingDegrees(), underWay(candidate));
        List<BelievedField> believed = TruthReduction.reduce(
                assembled, estimate, geometry, returned.tier(), knowledge.context().grants());
        Observation observation = spoof.distort(Observation.genuine(
                candidate.ship(),
                returned.tier(),
                returned.confidence(),
                estimate,
                Provenance.OWN_SENSORS,
                believed,
                now));
        KnowledgeOutcome outcome = ledger.observe(knowledge.context().id(), observation);
        if (!outcome.accepted()) {
            tally.observationsRefused++;
            return;
        }
        tally.observationsApplied++;
        if (!subsystems.isEmpty() && returned.tier().atLeast(ScanTier.DEEP)) {
            discovered.record(knowledge.context().id(), candidate.ship(), subsystems, now);
            tally.analysesRecorded++;
        }
    }

    /**
     * What each ready array returns against one candidate, each with its own envelope.
     *
     * <p>Per array rather than folded into one number, because an array's envelope is what decides
     * how deep its return can go. Folding first and deciding depth afterwards would attribute one
     * dish's look to another dish's capability.
     */
    private List<ArrayReturn> arrayReturns(
            ShipFrame frame,
            List<SensorContribution> ready,
            SensorCandidate candidate,
            List<SensorCandidate> allCandidates,
            int attenuation,
            int emission,
            TickStamp now) {
        boolean occluded = occluded(frame, candidate, allCandidates);
        List<ArrayReturn> returns = new ArrayList<>();
        for (SensorContribution array : ready) {
            Optional<SensorCapability> capability = SensorSuiteMath.arrayCapability(array);
            if (capability.isEmpty()) {
                continue;
            }
            WorldPoint origin = frame.toWorld(centreOf(array));
            WorldVector boresight = frame.toWorld(array.placement().forward());
            double range = origin.distanceTo(candidate.position());
            double aspect = SensorGeometry.aspectDegrees(boresight, origin, candidate.position());
            ObservationInput input = new ObservationInput(
                    candidate.ship(), range, aspect, occluded, attenuation, emission, 0, now);
            if (!input.withinEnvelope(capability.get())) {
                continue;
            }
            int signal = ScanProgression.signalPermille(
                    capability.get(), SensorSuiteMath.arrayQualityPermille(array), input, thresholds);
            if (signal < thresholds.basicFloorPermille()) {
                continue;
            }
            returns.add(new ArrayReturn(capability.get(), signal, range,
                    SensorGeometry.bearingDegrees(origin, candidate.position())));
        }
        return List.copyOf(returns);
    }

    /**
     * A hull between the two blocks the return. Bounded by the budget rather than by how many ships
     * happen to be nearby, so a crowded engagement costs a fixed number of checks.
     */
    private boolean occluded(
            ShipFrame frame, SensorCandidate candidate, List<SensorCandidate> allCandidates) {
        WorldPoint anchor = frame.toWorld(ModelPoint.ORIGIN);
        int checked = 0;
        for (SensorCandidate blocker : allCandidates) {
            if (checked >= budget.occluderChecksPerCandidate()) {
                return false;
            }
            if (blocker.ship().equals(candidate.ship())) {
                continue;
            }
            checked++;
            if (SensorGeometry.occludes(
                    anchor, candidate.position(), blocker.position(), blocker.radiusMetres())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The believed kinematics of a contact.
     *
     * <p>The uncertainty grows with distance and falls with the strength of the return, which is
     * what makes a faint contact at the edge of the envelope a region rather than a point. Both
     * sigmas stay server-side: ADR-0031's matrix has no field for them, and disclosing a
     * metre-valued uncertainty derived from range would hand a client back the exact range that
     * {@code RANGE_BAND} exists to withhold.
     */
    private static ContactEstimate estimateOf(
            SensorCandidate candidate, double rangeMetres, Confidence confidence) {
        double uncertainty = Math.max(1.0, rangeMetres / 100.0)
                * (1.0 + (1000 - confidence.permille()) / 250.0);
        return new ContactEstimate(
                candidate.position(),
                candidate.velocity(),
                uncertainty,
                uncertainty / 4.0,
                candidate.sizeMetres());
    }

    private static boolean underWay(SensorCandidate candidate) {
        return candidate.velocity().length() > 0.5;
    }

    private static ModelPoint centreOf(SensorContribution array) {
        return new ModelPoint(
                array.placement().cell().x() + 0.5,
                array.placement().cell().y() + 0.5,
                array.placement().cell().z() + 0.5);
    }

    private static List<SensorContribution> readyArrays(List<SensorContribution> contributions) {
        List<SensorContribution> ready = new ArrayList<>();
        for (SensorContribution contribution : contributions) {
            if (SensorSuiteMath.contributes(contribution) && contribution.state().ticksUntilSweep() == 0) {
                ready.add(contribution);
            }
        }
        return List.copyOf(ready);
    }

    /**
     * Arrays that swept take their heat and their revisit countdown; every other array cools,
     * whether or not it was able to contribute. An array that shut down on heat has to cool down
     * to come back, which is the whole point of the limit.
     */
    private void advanceArrays(
            List<SensorContribution> contributions,
            List<SensorContribution> ready,
            Optional<SuiteAssessment> assessed) {
        int revisit = assessed
                .map(assessment -> assessment.capability().revisitIntervalTicks())
                .orElse(1);
        for (SensorContribution contribution : contributions) {
            SensorArrayState next = ready.contains(contribution)
                    ? contribution.state().swept(contribution.tuning(), revisit)
                    : contribution.state().cooled(contribution.tuning());
            runtime.put(contribution.key(), next);
        }
    }

    private List<ObserverKnowledge> crewOf(ShipKey ship) {
        List<ObserverKnowledge> crew = new ArrayList<>();
        for (ObserverKnowledge knowledge : ledger.all()) {
            if (knowledge.context().ship().equals(ship)) {
                crew.add(knowledge);
            }
        }
        return crew;
    }

    /** One array's return against one candidate, with its envelope and the geometry it was taken at. */
    private record ArrayReturn(
            SensorCapability capability, int signalPermille, double rangeMetres, double bearingDegrees) {
    }

    /** One observer's best return: which array produced it and what it earned them. */
    private record EarnedReturn(ArrayReturn array, ScanReturn returned) {
    }

    /** Mutable per-tick counters, folded into an immutable result at the end. */
    private static final class Tally {

        private int shipsSwept;
        private int arraysSwept;
        private int candidatesConsidered;
        private int returnsProduced;
        private int observationsApplied;
        private int observationsRefused;
        private int analysesRecorded;

        private SensorSweepResult toResult() {
            return new SensorSweepResult(shipsSwept, arraysSwept, candidatesConsidered,
                    returnsProduced, observationsApplied, observationsRefused, analysesRecorded);
        }
    }
}
