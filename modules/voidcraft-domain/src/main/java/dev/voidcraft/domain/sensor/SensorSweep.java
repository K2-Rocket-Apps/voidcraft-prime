package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.EmissionMath;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObservationInput;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanProgression;
import dev.voidcraft.model.sensor.ScanReturn;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanFocusReadout;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorContribution;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.sensor.SuiteAssessment;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
    private ShipProbe probe = ShipProbe.OFF;
    private java.util.function.Function<ShipKey, ShipHandle> handles;

    public void profile(ShipProbe observer, java.util.function.Function<ShipKey, ShipHandle> lookup) {
        this.probe = observer;
        this.handles = lookup;
    }


    /**
     * How long a tighter estimate is kept against a coarser look at the same tier (plan 6.3, the fire-control array).
     *
     * <p>Half a second: longer than a fire-control array's slowest revisit (8 ticks, {@code PASSIVE}), so while one
     * holds the contact its estimate stands between its own looks, and short enough that a contact it has lost goes
     * back to the search array's estimate within a few of the search array's own revisits.
     */
    static final int TIGHTER_ESTIMATE_HOLD_TICKS = 10;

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
    private final RelationSource relations;
    private final SensorArrayRuntime runtime = new SensorArrayRuntime();

    private record Focus(ObserverId observer, ShipKey target, HullArea area, ScanFocusReadout.Phase phase) {
    }

    private final Map<ShipKey, Focus> focuses = new LinkedHashMap<>();

    private record Hold(HullArea area, long since, long last) {
    }

    private record Look(Optional<SurveyRegion> region, int heldTicks) {
        static final Look WHOLE = new Look(Optional.empty(), Integer.MAX_VALUE);
        static final Look HIDDEN = new Look(Optional.empty(), 0);
    }

    private final Map<ShipKey, LinkedHashMap<ShipKey, Hold>> holds = new LinkedHashMap<>();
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
        this(ledger, suites, world, truth, components, discovered, spoof, environment, budget,
                thresholds, emissionTuning, RelationSource.NONE);
    }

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
     * @param relations what each observing ship believes each target to be (Issue #224)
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
            EmissionTuning emissionTuning,
            RelationSource relations) {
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
        this.relations = Objects.requireNonNull(relations, "relations");
    }

    /** A standing Science preference applies only to that observer's ship and an existing plotted target. */
    public boolean setScanFocus(ObserverId observer, ShipKey target, Optional<HullArea> area) {
        Optional<ObserverKnowledge> held = ledger.knowledgeOf(observer);
        if (held.isEmpty() || !held.get().context().grants().contains(CommandDomain.SENSORS)) {
            return false;
        }
        ShipKey ship = held.get().context().ship();
        if (area.isEmpty()) {
            Focus current = focuses.get(ship);
            if (current != null && current.observer().equals(observer) && current.target().equals(target)) {
                focuses.remove(ship);
                return true;
            }
            return false;
        }
        if (held.get().of(target).filter(record -> record.state().plotted()).isEmpty()) {
            return false;
        }
        focuses.put(ship, new Focus(observer, target, area.get(), ScanFocusReadout.Phase.WAITING));
        return true;
    }

    /** Only the issuing observer may read the requested area and the result of the last look. */
    public Optional<ScanFocusReadout> scanFocus(ObserverId observer, ShipKey ship) {
        Focus order = focuses.get(ship);
        if (order == null || !order.observer().equals(observer)) {
            return Optional.empty();
        }
        return Optional.of(new ScanFocusReadout(order.area(), order.phase()));
    }

    private void reportFocus(ShipKey ship, ShipKey target, ScanFocusReadout.Phase phase) {
        Focus order = focuses.get(ship);
        if (order != null && order.target().equals(target) && order.phase() != phase) {
            focuses.put(ship, new Focus(order.observer(), target, order.area(), phase));
        }
    }

    /** Lease revocation cancels only the issuing seat's preference, preserving any newer Science order. */
    public void releaseScanFocus(ObserverId observer, ShipKey ship) {
        Focus current = focuses.get(ship);
        if (current != null && current.observer().equals(observer)) {
            focuses.remove(ship);
        }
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
        runtime.surveyLoans().refresh();
        discovered.retainObservers(ledger);
        focuses.entrySet().removeIf(entry -> ledger.knowledgeOf(entry.getValue().observer())
                .filter(held -> held.context().ship().equals(entry.getKey()))
                .filter(held -> held.context().grants().contains(CommandDomain.SENSORS))
                .flatMap(held -> held.of(entry.getValue().target()))
                .filter(record -> record.state().plotted()).isEmpty());
        List<ShipKey> crewed = crewedShips();
        if (crewed.isEmpty()) {
            return SensorSweepResult.IDLE;
        }
        Tally tally = new Tally();
        int sweeps = Math.min(budget.shipsPerTick(), crewed.size());
        for (int visited = 0; visited < sweeps; visited++) {
            ShipKey ship = crewed.get(Math.floorMod(shipCursor + visited, crewed.size()));
            probe.enter(probe.enabled() ? handles.apply(ship) : null, TickWork.SENSORS);
            try {
                sweepShip(ship, now, tally);
            } finally {
                probe.leave();
            }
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
        // A set rather than a list scan: this runs every tick, and a contains() over a growing list
        // would make the cheapest part of the sweep quadratic in the number of crewed hulls.
        Set<ShipKey> distinct = new LinkedHashSet<>();
        for (ObserverKnowledge knowledge : ledger.all()) {
            distinct.add(knowledge.context().ship());
        }
        holds.keySet().retainAll(distinct);
        List<ShipKey> ships = new ArrayList<>(distinct);
        ships.sort((left, right) -> Long.compare(left.value(), right.value()));
        return ships;
    }

    private void sweepShip(ShipKey ship, TickStamp now, Tally tally) {
        List<SensorContribution> contributions = suites.contributionsOf(ship, runtime);
        if (contributions.isEmpty()) {
            return;
        }
        Optional<SuiteAssessment> assessed = SensorSuiteMath.assess(contributions);
        // Everything that decides whether a sweep can happen at all is settled before any array
        // state is advanced. An array must not pay heat and reset its revisit countdown for a sweep
        // that never ran — which is what happened when the frame was resolved after this point: a
        // ship whose frame was briefly unresolvable came back with hot arrays and no contacts, and
        // a sustained failure would have held its whole suite permanently off-cadence.
        Optional<ShipFrame> frame = world.frameOf(ship);
        List<SensorContribution> ready = assessed.isEmpty() || frame.isEmpty()
                ? List.of()
                : readyArrays(contributions);
        advanceArrays(contributions, ready);
        runtime.retainOnly(ship, liveKeys(contributions));
        if (ready.isEmpty()) {
            return;
        }
        tally.shipsSwept++;
        tally.arraysSwept += ready.size();
        SuiteAssessment assessment = assessed.get();
        // The hull's own world position: its frame's world anchor, which is also where every candidate
        // is measured from (ShipDirectorySensorWorldView). Not frame.toWorld(ModelPoint.ORIGIN): on a
        // Valkyrien Skies ship the model origin is the shipyard's, tens of millions of metres from the
        // hull, and searching from there found no ship at all on a live server (Issue #171).
        WorldPoint anchor = frame.get().worldAnchor();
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
        Look look = surveyLook(ship, candidate.ship(), returns, now);
        Map<ObserverKnowledge, EarnedReturn> earned = new LinkedHashMap<>();
        ScanTier deepest = ScanTier.NONE;
        for (ObserverKnowledge knowledge : crew) {
            int heldTicks = knowledge.of(candidate.ship())
                    .map(ContactRecord::heldTicks)
                    .orElse(0);
            EarnedReturn best = bestFor(returns, Math.min(heldTicks, look.heldTicks()));
            if (best == null) {
                continue;
            }
            earned.put(knowledge, best);
            deepest = best.returned().tier().atLeast(deepest) ? best.returned().tier() : deepest;
        }
        if (earned.isEmpty()) {
            return;
        }
        Optional<SurveyRegion> region = deepest == ScanTier.DEEP ? look.region() : Optional.empty();
        boolean panel = deepest == ScanTier.DEEP && earned.entrySet().stream().allMatch(e ->
                SurveyDetail.admits(e.getValue().returned().tier(), e.getKey().context().grants())
                        && !e.getKey().context().grants().contains(CommandDomain.SENSORS));
        // One bounded scan for this crew. A new seat starts on the next first page. Other ships
        // surveying the same target have independent cursors, including when a return is refused.
        var pass = panel ? discovered.nextPass(earned.keySet().iterator().next().context().id(),
                candidate.ship(), now) : SurveyDetail.EMPTY;
        Optional<ComponentTruthContributor.Scan> scan = deepest.atLeast(ScanTier.BETTER)
                ? Optional.of(panel ? components.panelScan(candidate.ship(), region, pass)
                        : components.scan(candidate.ship(), region)) : Optional.empty();
        ShipTruth assembled = truth.assemble(candidate, deepest, scan);
        List<SubsystemIdentity> subsystems = deepest.atLeast(ScanTier.DEEP)
                ? components.identities(scan.orElseThrow()) : List.of();
        Optional<HullArea> area = region.map(SurveyRegion::area);
        boolean detailed = earned.entrySet().stream().anyMatch(e -> SurveyDetail.admits(
                e.getValue().returned().tier(), e.getKey().context().grants()));
        var detail = detailed ? components.detail(scan.orElseThrow()) : SurveyDetail.EMPTY;
        boolean gunner = panel || detailed && earned.entrySet().stream().anyMatch(e ->
                SurveyDetail.admits(e.getValue().returned().tier(), e.getKey().context().grants())
                        && !e.getKey().context().grants().contains(CommandDomain.SENSORS));
        var aspect = gunner
                ? truth.partitionOf(candidate.ship()).flatMap(box -> world.frameOf(candidate.ship())
                        .filter(ShipFrame::isUnitScale)
                        .flatMap(target -> box.toward(target.toModel(frame.worldAnchor()))))
                : Optional.<ShieldRegion>empty();
        earned.forEach((knowledge, best) -> applyObservation(
                knowledge, candidate, assembled, best, subsystems, area, detail, aspect, now, tally));
    }

    /**
     * A survey array pays its deep hold against the face it can see. Changing face restarts that clock.
     * The ordinary contact clock still limits each observer, and a hidden face still allows classification.
     */
    private Look surveyLook(ShipKey ship, ShipKey target, List<ArrayReturn> returns, TickStamp now) {
        ArrayReturn array = null;
        for (ArrayReturn candidate : returns) {
            if (candidate.capability().bestTier() == ScanTier.DEEP
                    && candidate.signalPermille() >= thresholds.deepFloorPermille()
                    && (array == null || candidate.signalPermille() > array.signalPermille())) {
                array = candidate;
            }
        }
        if (array == null) {
            reportFocus(ship, target, ScanFocusReadout.Phase.WAITING);
            return Look.WHOLE;
        }
        Optional<SurveyRegion.Partition> own = truth.partitionOf(ship);
        Optional<SurveyRegion.Partition> hull = truth.partitionOf(target);
        if (own.isEmpty() || hull.isEmpty() || hull.get().longest() <= 3 * own.get().longest()) {
            reportFocus(ship, target, ScanFocusReadout.Phase.WHOLE_HULL);
            return Look.WHOLE;
        }
        Optional<HullArea> focus = Optional.ofNullable(focuses.get(ship))
                .filter(order -> order.target().equals(target)).map(Focus::area);
        Optional<ShipFrame> frame = world.frameOf(target);
        Optional<SurveyRegion> region = frame.isEmpty() ? Optional.empty() : SurveyRegion.select(
                hull.get(), frame.get(), array.origin(), array.facing(), array.capability(), focus);
        LinkedHashMap<ShipKey, Hold> shipHolds = holds.computeIfAbsent(ship, ignored -> new LinkedHashMap<>());
        Hold previous = shipHolds.remove(target);
        if (region.isEmpty()) {
            reportFocus(ship, target, ScanFocusReadout.Phase.OUT_OF_VIEW);
            return Look.HIDDEN;
        }
        reportFocus(ship, target, ScanFocusReadout.Phase.SURVEYING);
        long tick = now.tick();
        HullArea area = region.get().area();
        long since = previous != null && previous.area() == area
                && tick - previous.last() < ledger.decayPolicy().staleAfterTicks() ? previous.since() : tick;
        while (shipHolds.size() >= budget.analysedTargetsPerObserver()) {
            shipHolds.remove(shipHolds.keySet().iterator().next());
        }
        shipHolds.put(target, new Hold(area, since, tick));
        return new Look(region, (int) Math.max(0L, Math.min(Integer.MAX_VALUE, tick - since)));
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
        double sigma = Double.MAX_VALUE;
        for (ArrayReturn candidate : returns) {
            Optional<ScanReturn> returned = ScanProgression.tierFor(
                    candidate.capability(), candidate.signalPermille(), heldTicks, thresholds);
            if (returned.isEmpty()) {
                continue;
            }
            sigma = Math.min(sigma, uncertaintyOf(candidate.rangeMetres(), returned.get().confidence())
                    * candidate.estimatePermille() / 1000.0);
            EarnedReturn earned = new EarnedReturn(candidate, returned.get(), 0.0);
            if (best == null || deeperOrStronger(earned, best)) {
                best = earned;
            }
        }
        return best == null ? null : new EarnedReturn(best.array(), best.returned(), sigma);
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
            Optional<HullArea> area,
            SurveyDetail detail,
            Optional<ShieldRegion> aspect,
            TickStamp now,
            Tally tally) {
        ScanReturn returned = best.returned();
        Optional<ContactRecord> held = knowledge.of(candidate.ship());
        if (held.isPresent() && held.get().tier().atLeast(returned.tier())
                && held.get().tier() != returned.tier() && !orphaned(held.get(), now)) {
            // A shallower look adds nothing to knowledge the observer already holds more deeply,
            // and submitting it would replace the deeper reading: the ledger takes the observation's
            // tier as the contact's tier. On a hull carrying both instruments the fast search array
            // is ready roughly three times in every survey interval, so without this the survey
            // array's analysis survived exactly one tick in thirty. Depth is shed by decay, on its
            // own schedule, which is the mechanism ADR-0031 gave it.
            refreshRelation(knowledge, held.get(), candidate.ship(), now);
            refreshEstimate(knowledge, candidate, best, now);
            tally.observationsSkipped++;
            return;
        }
        if (held.isPresent() && keepsTighterEstimate(held.get(), returned.tier(), best.sigmaMetres(), now)) {
            // Plan 6.3: a fire-control array's estimate stands against a coarser look at the same tier while it is
            // fresh. Otherwise the search array, sweeping between the fire-control array's own looks, put the wide
            // estimate back every time it swept and the guns aimed at whichever array had looked last.
            refreshRelation(knowledge, held.get(), candidate.ship(), now);
            tally.observationsSkipped++;
            return;
        }
        ContactEstimate estimate = estimateOf(candidate, best.sigmaMetres());
        ObservationGeometry geometry = new ObservationGeometry(
                best.array().rangeMetres(), best.array().bearingDegrees(), underWay(candidate),
                relations.relationOf(candidate.ship(), knowledge.context().ship()), aspect);
        List<BelievedField> believed = TruthReduction.reduce(
                assembled, estimate, geometry, returned.tier(), knowledge.context().grants());
        PowerNetworkSurvey networks = PowerNetworkSurvey.NONE;
        if (returned.tier() == ScanTier.DEEP && DisclosureMatrix.INSTANCE.row(KnowledgeField.POWER_TOPOLOGY)
                .admits(knowledge.context().grants())) {
            var observer = knowledge.context().id();
            var extra = SurveyDetail.admits(returned.tier(), knowledge.context().grants())
                    ? discovered.preview(observer, candidate.ship(), subsystems, detail, now) : SurveyDetail.EMPTY;
            networks = PowerNetworkSurvey.analyse(subsystems, components.publishedPower(candidate.ship()),
                    discovered.networksOf(observer, candidate.ship()), extra);
            if (!networks.readings().isEmpty()) {
                believed = new ArrayList<>(believed);
                for (var reading : networks.readings()) {
                    believed.add(new BelievedField(KnowledgeField.POWER_TOPOLOGY,
                            reading.encode(), DisclosurePrecision.EXACT));
                }
            }
        }
        Observation observation = spoof.distort(knowledge.context().ship(), Observation.genuine(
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
        if (returned.tier().atLeast(ScanTier.DEEP) && !observation.spoofed()
                && knowledge.of(candidate.ship()).filter(record -> record.tier() == ScanTier.DEEP).isPresent()) {
            var heldDetail = SurveyDetail.admits(returned.tier(), knowledge.context().grants())
                    ? detail : SurveyDetail.EMPTY;
            discovered.record(knowledge.context().id(), candidate.ship(), subsystems, now, area, networks, heldDetail);
            tally.analysesRecorded++;
        }
    }

    /**
     * Whether a deeper reading the skip above would keep is one nobody refreshes any longer: a crewmate's shared
     * analysis whose sharer has stood up (task #53).
     *
     * <p>Depth is shed by decay one tier every {@code tierDropTicks}, but a track goes stale after
     * {@code staleAfterTicks} without a refresh, and from {@code DEEP} the second comes first. While the sharer
     * sat, the share step refreshed the copy; once they stood up, the skip kept discarding this observer's own
     * looks at a hull its sensors still saw until the copy went stale, and ENGAGE ALL, whose seat held it, let
     * its target go for seven seconds the moment the player who ordered it clicked out of the console. So a
     * shared reading not refreshed for {@code staleAfterTicks - degradeAfterTicks} (4 s by default) gives way to
     * this observer's own look, at the cost of the depth it can no longer vouch for. That leaves
     * {@code degradeAfterTicks} for the look to land before the track would go stale, several revisits of any
     * array, and keeps a sharer who is still seated, refreshing a busy plot more slowly than a quiet one, sharing
     * its depth. An observer's own deep reading is kept as before: its own survey array refreshes it.
     */
    private boolean orphaned(ContactRecord held, TickStamp now) {
        DecayPolicy decay = ledger.decayPolicy();
        return held.provenance() != Provenance.OWN_SENSORS
                && now.tick() - held.lastObserved().tick() >= decay.staleAfterTicks() - decay.degradeAfterTicks();
    }

    /**
     * Whether the record already holds a tighter estimate than this look can make, taken recently enough to stand.
     *
     * <p>Only the observer's own reading at the same tier: a deeper look is never skipped for its estimate, a
     * crewmate's shared reading gives way to the observer's own look as {@link #orphaned} says, and a stale tight
     * estimate gives way to a fresh coarse one.
     */
    private static boolean keepsTighterEstimate(ContactRecord held, ScanTier tier, double sigmaMetres, TickStamp now) {
        // Every real analysis refreshes depth. Discarding the survey dish's DEEP look because a
        // tighter estimate arrived just before it can leave more than a decay interval between
        // analyses. Once the hold resets, the shallower returns cannot renew that lost depth.
        return tier != ScanTier.DEEP && held.tier() == tier
                && held.provenance() == Provenance.OWN_SENSORS
                && held.estimate().positionSigmaMetres() < sigmaMetres
                && now.tick() - held.lastObserved().tick() < TIGHTER_ESTIMATE_HOLD_TICKS;
    }

    /**
     * Gives a deeply held contact the tighter estimate a shallower look made (plan 6.3, the fire-control array).
     *
     * <p>The skip above keeps an analysis against a classification, which is right for its depth and was wrong for
     * its estimate: a survey array's analysis kept its own, wider estimate while a fire-control array held the same
     * contact at {@code BETTER} every four ticks. So the estimate, and the two kinematic fields reduced from it, are
     * replaced in place when this look's is tighter; the tier, the confidence, the time of the last observation and
     * every other field are the analysis's own, so depth still decays on its own schedule.
     *
     * <p>Never while an electronic-warfare effect holds the pair, and never over a spoofed reading: the overlay is the
     * only thing that may decide what a jammed or decoyed contact's estimate is, and an in-place refresh would put the
     * truth back past it.
     */
    private void refreshEstimate(
            ObserverKnowledge knowledge, SensorCandidate candidate, EarnedReturn best, TickStamp now) {
        Optional<ContactRecord> current = knowledge.of(candidate.ship());
        if (current.isEmpty()) {
            return;
        }
        ContactRecord held = current.get();
        if (held.spoofed() || held.provenance() != Provenance.OWN_SENSORS
                || best.sigmaMetres() >= held.estimate().positionSigmaMetres()
                || spoof.effectOn(knowledge.context().ship(), candidate.ship(), now).isPresent()) {
            return;
        }
        ContactEstimate estimate = estimateOf(candidate, best.sigmaMetres());
        List<BelievedField> refreshed = new ArrayList<>(held.believed().size());
        for (BelievedField field : held.believed()) {
            if (field.field() == KnowledgeField.ESTIMATED_POSITION) {
                refreshed.add(new BelievedField(field.field(), TruthReduction.quantised(estimate.position().x(),
                        estimate.position().y(), estimate.position().z(), field.precision()), field.precision()));
            } else if (field.field() == KnowledgeField.ESTIMATED_VELOCITY) {
                refreshed.add(new BelievedField(field.field(), TruthReduction.quantised(estimate.velocity().x(),
                        estimate.velocity().y(), estimate.velocity().z(), field.precision()), field.precision()));
            } else {
                refreshed.add(field);
            }
        }
        knowledge.put(new ContactRecord(held.token(), held.target(), held.state(), held.tier(), held.observedTier(),
                held.confidence(), held.lastObserved(), held.provenance(), held.share(), estimate, refreshed,
                held.heldTicks(), held.spoofed()), now);
    }

    /**
     * Keeps a deeply held contact's relation current when a shallower look is skipped (Issue #224).
     *
     * <p>The skip above keeps the deeper reading, and with it the relation that reading carried. A
     * contact held at {@code DEEP} and seen only by a shallower array until its tier decays would
     * otherwise keep reading neutral for seconds after its crew locked on — while a decoy beside it,
     * re-observed every tick, turned hostile at once. So the one field this look can still vouch for
     * is refreshed in place. It is replaced only where the held record already carries it, so a tier
     * that withholds the relation still withholds it.
     */
    private void refreshRelation(
            ObserverKnowledge knowledge, ContactRecord held, ShipKey target, TickStamp now) {
        Optional<IffRelation> relation = relations.relationOf(target, knowledge.context().ship());
        if (relation.isEmpty()) {
            return;
        }
        DisclosedValue.Bucket assessed = relation.orElseThrow().bucket();
        List<BelievedField> refreshed = new ArrayList<>(held.believed().size());
        boolean changed = false;
        for (BelievedField field : held.believed()) {
            if (field.field() == KnowledgeField.IFF_RELATION && !field.value().equals(assessed)) {
                refreshed.add(new BelievedField(field.field(), assessed, field.precision()));
                changed = true;
            } else {
                refreshed.add(field);
            }
        }
        if (changed) {
            knowledge.put(new ContactRecord(held.token(), held.target(), held.state(), held.tier(),
                    held.observedTier(), held.confidence(), held.lastObserved(), held.provenance(), held.share(),
                    held.estimate(), refreshed, held.heldTicks(), held.spoofed()), now);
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
            Optional<ContactRecord> focus = runtime.surveyLoans().focusOf(array.key());
            if (focus.isPresent()) {
                if (!focus.get().target().equals(candidate.ship())) {
                    continue;
                }
                // Steer from the actual array to the seat's estimate. Bad intelligence can still miss.
                WorldVector bearing = focus.get().estimate().position().minus(origin);
                if (bearing.length() > 0.0) {
                    boresight = bearing;
                }
            }
            double range = origin.distanceTo(candidate.position());
            double aspect = SensorGeometry.aspectDegrees(boresight, origin, candidate.position());
            ObservationInput input = new ObservationInput(
                    candidate.ship(), range, aspect, occluded, attenuation, emission, 0, now);
            if (!input.withinEnvelope(capability.get())) {
                continue;
            }
            int signal = array.listening()
                    ? ScanProgression.listeningSignalPermille(
                            capability.get(), SensorSuiteMath.arrayQualityPermille(array), input)
                    : ScanProgression.signalPermille(
                            capability.get(), SensorSuiteMath.arrayQualityPermille(array), input, thresholds);
            if (signal < thresholds.basicFloorPermille()) {
                continue;
            }
            returns.add(new ArrayReturn(capability.get(), signal, range,
                    SensorGeometry.bearingDegrees(origin, candidate.position()), array.tuning().estimatePermille(),
                    origin, boresight));
        }
        return List.copyOf(returns);
    }

    /**
     * A hull between the two blocks the return. Bounded by the budget rather than by how many ships
     * happen to be nearby, so a crowded engagement costs a fixed number of checks.
     */
    private boolean occluded(
            ShipFrame frame, SensorCandidate candidate, List<SensorCandidate> allCandidates) {
        WorldPoint anchor = frame.worldAnchor();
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
     * The believed kinematics of a contact — believed, and actually lossy.
     *
     * <p>The uncertainty grows with distance and falls with the tier, which is what makes a faint
     * contact at the edge of the envelope a region rather than a point. It is then <em>applied</em>,
     * by snapping the believed position and velocity onto a grid that coarse. That step is the
     * difference between an estimate and truth wearing a nicer name, and leaving it out was a real
     * defect: the sigma was computed, carried, and never spent, so a marginal contact at three
     * kilometres plotted to the centimetre exactly like one alongside, and {@code ESTIMATED_POSITION}
     * at {@code DEEP} handed back the exact transform the whole subsystem exists to withhold.
     *
     * <p>Snapping rather than perturbing, and no randomness anywhere. A deterministic reduction is
     * reproducible on a restart, identical for two observers who earned the same tier, and free of
     * the frame-to-frame jitter a per-tick random offset would put on a client's plot — and it
     * cannot be averaged away by watching a stationary contact for long enough, which is exactly
     * what repeated random error can.
     *
     * <p>Snapping to the <em>nearest</em> quantum rather than the one below it. Issue #174: the
     * quantiser floored, and flooring is not a reduction, it is a translation. Every coordinate
     * moved down and none moved up, so a belief was displaced by half a quantum on average in a
     * direction fixed in the world rather than by an amount fixed in an unknown one — two observers
     * on opposite sides of the same hull agreed on which way it was wrong, which is the one thing
     * an uncertainty must never do. Issue #31's cascade showed it costing a guided round a cell:
     * a hull at {@code (2000, 80, 2000)} seen from 159 m was believed at {@code (1998.67, 79.50,
     * 1998.67)}, short in x, y and z at once. See {@link #snap(double, double)} for what the
     * nearest-quantum reduction guarantees instead.
     *
     * <p>Both sigmas stay server-side regardless. ADR-0031's matrix has no field for them, and a
     * metre-valued uncertainty derived from range would hand back the range that
     * {@code RANGE_BAND} exists to withhold.
     */
    private static ContactEstimate estimateOf(SensorCandidate candidate, double uncertainty) {
        return new ContactEstimate(
                snap(candidate.position(), uncertainty),
                snap(candidate.velocity(), uncertainty / 4.0),
                uncertainty,
                uncertainty / 4.0,
                candidate.sizeMetres());
    }

    /**
     * The uncertainty of one array's look, before its own estimate term: wider with range, narrower with the tier.
     *
     * @param rangeMetres how far the array is from the contact
     * @param confidence the confidence the array's earned tier is disclosed at
     * @return the position sigma, in metres, at least one
     */
    private static double uncertaintyOf(double rangeMetres, Confidence confidence) {
        return Math.max(1.0, rangeMetres / 100.0) * (1.0 + (1000 - confidence.permille()) / 250.0);
    }

    private static WorldPoint snap(WorldPoint point, double quantumMetres) {
        return new WorldPoint(
                snap(point.x(), quantumMetres),
                snap(point.y(), quantumMetres),
                snap(point.z(), quantumMetres));
    }

    private static WorldVector snap(WorldVector vector, double quantumMetres) {
        return new WorldVector(
                snap(vector.x(), quantumMetres),
                snap(vector.y(), quantumMetres),
                snap(vector.z(), quantumMetres));
    }

    /**
     * One coordinate, reduced onto the quantum grid, with three guarantees.
     *
     * <p><strong>Bounded.</strong> The reduced value is the grid point nearest the truth, so over
     * any coordinate and quantum this path can produce — a world coordinate, and a quantum between a
     * sixteenth of a metre and a hundred and eleven metres — the error never exceeds half a quantum on any axis and
     * the displacement of the point never exceeds half a quantum times the square root of three.
     * Flooring bounded it at a whole quantum per axis and spent that budget in one direction.
     *
     * <p><strong>Unsigned, in the sense that matters.</strong> {@code Math.rint} is odd about zero,
     * so {@code snap(-v)} is exactly {@code -snap(v)} for every input, sign of a zero included. The
     * sign of the error is therefore a function of where the target sits <em>within</em> its
     * quantum cell and of nothing else: not of which side of the world origin it is on, not of the
     * bearing from any observer, not of anything a client could learn and then correct for. Mirror
     * a whole engagement through the origin and the belief mirrors with it, which flooring does not
     * do. Over any set of positions spread across the grid the signed error averages to zero per
     * axis rather than to minus half a quantum — the property {@code SensorSweepTest} asserts, and
     * the one flooring failed.
     *
     * <p>Oddness is why nothing normalises the negative zero a coordinate just short of the origin
     * produces. Turning {@code -0.0} into {@code 0.0} was written here first and an independent
     * review of Issue #174 caught what it cost: {@code WorldPoint} is a record, so its
     * {@code equals} compares doubles by their bits, and the mirror of a belief with a zero axis
     * stopped being the belief of the mirrored engagement. A believed {@code -0.0} metres is the
     * same point and the same error as {@code 0.0}; a guarantee with an exception in it is not the
     * same guarantee.
     *
     * <p><strong>Still deterministic.</strong> {@code Math.rint} is exactly specified — nearest, and
     * ties to even — so it carries no platform variance and nothing here consults a clock, a seed,
     * or the observer. ADR-0031 Decision D3's reduction is reproducible across a restart and
     * identical for two observers who earned the same tier, exactly as before. Ties to even rather
     * than ties away from zero for the same reason the rest of this is: {@code Math.round} resolves
     * a tie upward on both sides of zero, which is a bias of its own, small but in a fixed world
     * direction again.
     *
     * @param value the true coordinate, in metres
     * @param quantumMetres the grid the tier and range justify; the millimetre floor is unreachable
     *     from {@code estimateOf}, whose smallest quantum is a sixteenth of a metre (a fire-control
     *     array's velocity), and guards a future caller rather than this one
     * @return the grid point nearest the truth
     */
    private static double snap(double value, double quantumMetres) {
        double quantum = Math.max(1.0e-3, quantumMetres);
        return Math.rint(value / quantum) * quantum;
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

    /**
     * The arrays that currently exist on this ship, so the live runtime can forget the ones that
     * do not. Without this the runtime grows by one entry every time a dish is destroyed and
     * rebuilt, which is a server-side store a player can grow by playing.
     */
    private static Set<ComponentKey> liveKeys(List<SensorContribution> contributions) {
        Set<ComponentKey> keys = new HashSet<>();
        for (SensorContribution contribution : contributions) {
            keys.add(contribution.key());
        }
        return keys;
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
     * Arrays that swept take their own heat and their own revisit countdown; every other array
     * cools, whether or not it was able to contribute. An array that shut down on heat has to cool
     * down to come back, which is the whole point of the limit.
     *
     * <p>"Their own" is load-bearing and was wrong once. The suite's assessed revisit interval is
     * the <em>minimum</em> across contributing arrays, so handing it to every array made the
     * slowest array inherit the fastest one's cadence — and fitting a fast search array beside a
     * slow survey array drove the survey array at roughly three times its tuned rate until it cooked
     * itself and the crew could never earn an analysis again. Owning both instruments was strictly
     * worse than owning one, which inverts the whole point of having two types.
     */
    private void advanceArrays(
            List<SensorContribution> contributions, List<SensorContribution> ready) {
        Set<ComponentKey> swept = new HashSet<>();
        for (SensorContribution contribution : ready) {
            swept.add(contribution.key());
        }
        for (SensorContribution contribution : contributions) {
            SensorArrayState next = swept.contains(contribution.key())
                    ? contribution.state().swept(contribution.tuning(), revisitOf(contribution))
                    : contribution.state().cooled(contribution.tuning());
            runtime.put(contribution.ship(), contribution.key(), next);
        }
    }

    /**
     * One array's own revisit interval, after its damage, heat, and mode.
     *
     * @param contribution the array, which has just swept and is therefore contributing
     * @return the interval, saturating at one tick for an array whose envelope cannot be computed
     */
    private static int revisitOf(SensorContribution contribution) {
        return SensorSuiteMath.arrayCapability(contribution)
                .map(SensorCapability::revisitIntervalTicks)
                .orElse(1);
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
    private record ArrayReturn(SensorCapability capability, int signalPermille, double rangeMetres,
            double bearingDegrees, int estimatePermille, WorldPoint origin, WorldVector facing) {
    }

    /**
     * One observer's best return: which array produced it, what it earned them, and the tightest position estimate
     * any array that returned made (plan 6.3). The tier is the deepest array's; the estimate is the tightest's, because
     * each is a fact about one instrument and neither is a sum of signal.
     */
    private record EarnedReturn(ArrayReturn array, ScanReturn returned, double sigmaMetres) {
    }

    /** Mutable per-tick counters, folded into an immutable result at the end. */
    private static final class Tally {

        private int shipsSwept;
        private int arraysSwept;
        private int candidatesConsidered;
        private int returnsProduced;
        private int observationsApplied;
        private int observationsRefused;
        private int observationsSkipped;
        private int analysesRecorded;

        private SensorSweepResult toResult() {
            return new SensorSweepResult(shipsSwept, arraysSwept, candidatesConsidered,
                    returnsProduced, observationsApplied, observationsRefused, observationsSkipped,
                    analysesRecorded);
        }
    }
}
