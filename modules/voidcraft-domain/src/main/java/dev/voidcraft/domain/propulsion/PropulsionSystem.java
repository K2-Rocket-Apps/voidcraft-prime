package dev.voidcraft.domain.propulsion;

import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerDistributionLookup;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.FlightEnvironment;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.AllocationSettings;
import dev.voidcraft.model.propulsion.ControlAllocator;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionFault;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.propulsion.PropulsionResult;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative placement-aware propulsion: feasibility, allocation, and one wrench per tick.
 *
 * <p>The tick shape mirrors {@link dev.voidcraft.domain.shield.ShieldSystem}, including how the
 * physics view is pinned: {@link #bindActiveShips} captures {@code kinematicsOf} at the start of
 * the tick — the same place shields bind {@code frameOf} — and {@link #solve} in P6 reads only
 * that bound view, so a late caller cannot hand the solver a fresher answer than the tick's.
 * A review found the first revision reading {@code kinematicsOf} at solve time and calling it
 * P1-fixed; binding is what makes the claim true. Intent arrives in P3 through
 * {@link PropulsionCommands}, materially changed demand throttles are committed back to component
 * extensions in P8, and {@link #publish} delivers exactly one {@link ActuatorFrame} per active
 * ship in P10 — a ship with nothing to ask still publishes a zero wrench, which is the contract
 * {@link ShipKinematics} documents.
 *
 * <p><b>The cache is dirty-driven; the solve is per-ship work.</b> The per-ship actuator sample
 * cache is rebuilt from the registry's capability index only when a component event touched an
 * actuator on that ship; an unchanged ship reuses its samples tick after tick. The solve itself
 * is {@code O(actuators)} per active ship per tick — measured in
 * {@code ControlAllocatorBenchmarkTest} at microseconds against the P6 budget — never a scan
 * proportional to blocks or to all components. A feasibility-changing component event advances
 * the ship's {@link ActuatorGeneration} immediately, coalesced once per dirty period, so P1 can
 * reject {@code ACTUATOR_GENERATION_STALE} before the next P6 cache rebuild. The cache itself is
 * still rebuilt lazily; the version publication is the event, not {@code samplesOf}. A
 * demand-throttle write-back — this class's own P8 commit — deliberately never turns the
 * generation over: it changes no feasibility input, and a generation that advanced every tick
 * would mark every physics result stale the moment a consumer does land. Issue #13's
 * {@code PhysicsResultIngestor} is the P1 consumer of that label.
 *
 * <p>Solutions are retained per ship for diagnostics: what was asked, what was achievable, every
 * actuator's contribution, and the named reason for every exclusion.
 */
@CalledOn(ThreadRole.GAME)
public final class PropulsionSystem implements ShipLifecycleListener, ComponentListener {
    private ShipProbe probe = ShipProbe.OFF;

    /** Install an optional server-thread observer for existing per-vessel batches. */
    public void profile(ShipProbe probe) {
        this.probe = java.util.Objects.requireNonNull(probe);
    }


    /**
     * A demand throttle is committed back to a component only when it moved at least this much,
     * so a ship holding steady thrust does not re-dirty its components every tick.
     */
    public static final double DEMAND_COMMIT_EPSILON = 1e-3;

    private final ComponentRegistry components;
    private PowerDistributionLookup distribution = PowerDistributionLookup.BALANCED;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, BoundView> views = new LinkedHashMap<>();
    private final Map<ShipKey, AccelerationRequest> requests = new LinkedHashMap<>();
    private final Map<ShipKey, CachedSamples> sampleCache = new LinkedHashMap<>();
    /** Where each ship's swivel nozzles point (ADR-0197); only ships that have any are in it. */
    private final Map<ShipKey, SwivelNozzles> nozzles = new LinkedHashMap<>();
    private final Set<ShipKey> dirtySets = new LinkedHashSet<>();
    private final Map<ShipKey, ActuatorGeneration> generations = new LinkedHashMap<>();
    private final Map<ShipKey, PropulsionSolution> solutions = new LinkedHashMap<>();
    private final Map<ShipKey, PropulsionFault> lastSolveFaults = new LinkedHashMap<>();
    private final Map<ShipKey, Long> frameVersions = new LinkedHashMap<>();
    private final Map<ShipKey, ActuatorFrame> publishedFrames = new LinkedHashMap<>();
    private final Map<ShipKey, Wrench> publishedExternal = new LinkedHashMap<>();
    private final Map<ShipKey, Long> journalSequences = new LinkedHashMap<>();
    private final Map<ShipKey, JournalKey> lastJournaled = new LinkedHashMap<>();
    private ExternalWrenchSource external = ExternalWrenchSource.NONE;
    private ExternalWrenchSource impulses = ExternalWrenchSource.NONE;

    /**
     * @param components the live registry actuators are discovered from
     */
    public PropulsionSystem(ComponentRegistry components) {
        this(components, Optional.empty());
    }

    /**
     * @param components the live registry actuators are discovered from
     * @param journal optional causal journal; empty skips appends
     */
    public PropulsionSystem(ComponentRegistry components, Optional<BoundedCausalJournal> journal) {
        this.components = Objects.requireNonNull(components, "components");
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /**
     * Installs the source of wrenches the ship's own actuators do not produce — the tractor beam's
     * spring (ADR-0072) — which {@link #publish} composes into the one actuator frame. A composition
     * root installs it once, before the first tick; the default is {@link ExternalWrenchSource#NONE}.
     *
     * @param source the external wrench source
     */
    public void useExternalWrenches(ExternalWrenchSource source) {
        this.external = Objects.requireNonNull(source, "source");
    }

    /**
     * Installs the source of one-time impulses (Issue #672: a shield bubble resisting a hull). The answer's wrench is
     * read as an impulse, N s and N m s, and published as {@link ActuatorFrame#impulse}, which the physics thread
     * applies once, on the first step it reads the frame. A composition root installs it once, before the first tick;
     * the default is {@link ExternalWrenchSource#NONE}.
     *
     * @param source the impulse source, stamped like an external wrench
     */
    public void useExternalImpulses(ExternalWrenchSource source) {
        this.impulses = Objects.requireNonNull(source, "source");
    }

    /**
     * Reads each ship's power distribution from her Helm (task #35, ADR-0098): above a balanced engine share, her
     * actuators' rated thrust is raised by the engines' factor; below it every actuator but a lift engine is rated
     * down by it, so weight support is never starved ({@link ThrusterTypes#enginePipScale}). The Helm also scales
     * her stick. A composition root installs it once, before the first tick; without it every ship is balanced.
     *
     * @param lookup where the distribution is kept
     */
    public void useDistribution(PowerDistributionLookup lookup) {
        this.distribution = Objects.requireNonNull(lookup, "lookup");
    }

    /**
     * The Helm's engines' factor for a ship, pips over four. {@link ThrusterTypes#enginePipScale} says what it
     * does to each actuator.
     */
    private double enginesFactor(ShipKey key) {
        return distribution.distributionOf(key).factor(PowerFamily.ENGINES);
    }

    /**
     * Records the active incarnations and binds the physics view this tick's solves must use.
     *
     * <p>Legal from P2 onward, after the P1 view is fixed — the same place
     * {@code ShieldSystem.bindActiveFrames} binds {@code frameOf} — so every later phase reads
     * one answer however late it runs. A ship whose view is withheld this tick binds nothing and
     * its solve reports {@code PHYSICS_VIEW_UNAVAILABLE}. The lifecycle listener keeps handles
     * current across transitions; the epoch-monotonic guard here refuses a stale handle from a
     * directory that has not caught up.
     *
     * @param directory the active set
     * @param state the tick's physics view
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P3_INGEST_COMMANDS})
    public void bindActiveShips(ShipDirectory directory, ShipStatePort state) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(state, "state");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.PROPULSION);
            try {
                observeHandle(ship);
                ShipResult<ShipKinematics> view = state.kinematicsOf(ship);
                if (view.isAvailable()) {
                    views.put(ship.ship(), new BoundView(ship, view.orElseThrow()));
                } else {
                    views.remove(ship.ship());
                }
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Stores one ship's demanded acceleration, replacing the previous demand.
     *
     * <p>Called through {@link PropulsionCommands}, which is where a client origin is refused.
     * Validation here is identity, not lifecycle: a demand stored for a non-{@code ACTIVE}
     * incarnation's current handle is cleared by the next lifecycle fence and is never solved
     * while the ship is inactive, and refusal-by-lifecycle-state belongs to Issue #13's session
     * surface, which owns command admission.
     *
     * @param ship the incarnation the caller resolved
     * @param request the demanded accelerations
     * @return the stored request, or a named fault
     */
    @CalledIn({TickPhase.P3_INGEST_COMMANDS, TickPhase.P6_SOLVE_SYSTEMS})
    PropulsionResult<AccelerationRequest> requestAcceleration(
            ShipHandle ship, AccelerationRequest request) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(request, "request");
        PropulsionResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return PropulsionResult.unavailable(live.fault().orElseThrow());
        }
        requests.put(ship.ship(), request);
        return PropulsionResult.of(request);
    }

    /**
     * Solves every active ship against the view {@link #bindActiveShips} pinned.
     *
     * @param directory the active set
     * @param tick the current tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipDirectory directory, TickStamp tick) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(tick, "tick");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.PROPULSION);
            try {
                observeHandle(ship);
                solveOne(ship, tick);
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Solves one ship against the bound view. Public for tests and per-ship budgeting callers.
     *
     * @param ship the incarnation
     * @param tick the current tick
     * @return the committed solution, or a named fault
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public PropulsionResult<PropulsionSolution> solveOne(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        PropulsionResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return PropulsionResult.unavailable(live.fault().orElseThrow());
        }
        ShipKey key = ship.ship();
        BoundView bound = views.get(key);
        if (bound == null || !bound.handle().equals(ship)) {
            PropulsionFault fault = PropulsionFault.of(PropulsionFaultCode.PHYSICS_VIEW_UNAVAILABLE, ship);
            lastSolveFaults.put(key, fault);
            return PropulsionResult.unavailable(fault);
        }
        lastSolveFaults.remove(key);
        ShipKinematics kinematics = bound.kinematics();
        AccelerationRequest request = requests.getOrDefault(key, AccelerationRequest.ZERO);
        List<ActuatorSample> samples = samplesOf(key);
        ActuatorGeneration generation = generations.getOrDefault(key, ActuatorGeneration.INITIAL);
        samples = aimed(key, samples, request, kinematics);
        // Alignment judges the maneuver, not the weight support under it (AccelerationRequest).
        ActuatorFeasibility feasibility = admittedForTheHold(
                ActuatorFeasibility.reduce(samples, request.maneuverForce(kinematics.mass())), samples,
                request.supportMetresPerSecondSquared(), kinematics.frame());
        if (!canSupport(feasibility, request.supportMetresPerSecondSquared())) {
            // Nothing aboard pushes against gravity: asking for support would only report a
            // residual no actuator can close, and change nothing else the allocator decides.
            request = request.withoutSupport();
        }
        Wrench demand = request.demandedWrench(kinematics.mass(), kinematics.momentOfInertia());
        AllocationSettings settings = AllocationSettings.scaledTo(
                feasibility.feasible(), kinematics.mass().centreOfMassInModel());
        if (nozzles.containsKey(key)) {
            settings = SwivelNozzles.settings(settings);
        }
        AllocationResult allocation = ControlAllocator.allocateAttitudeFirst(
                demand, request.supportMetresPerSecondSquared().scaled(kinematics.mass().massKg()), feasibility,
                kinematics.mass().centreOfMassInModel(), settings);
        PropulsionSolution solution = new PropulsionSolution(
                ship, tick, request, demand, feasibility, allocation, generation);
        solutions.put(key, solution);
        journalTransition(solution);
        return PropulsionResult.of(solution);
    }

    /**
     * The ship's engines with every swivel nozzle turned for this tick (ADR-0197). A ship with none is answered
     * exactly as she came in.
     */
    private List<ActuatorSample> aimed(ShipKey key, List<ActuatorSample> samples, AccelerationRequest request,
            ShipKinematics kinematics) {
        Set<ComponentKey> swivels = sampleCache.get(key).swivels();
        if (swivels.isEmpty()) {
            nozzles.remove(key);
            return samples;
        }
        return nozzles.computeIfAbsent(key, k -> new SwivelNozzles()).turned(samples, swivels,
                ActuatorFeasibility.reduce(samples, request.maneuverForce(kinematics.mass())),
                request.demandedWrench(kinematics.mass(), kinematics.momentOfInertia()),
                kinematics.mass().centreOfMassInModel());
    }

    /**
     * How hard a ship's working swivel engines can push her one way between them (ADR-0197). An engine whose mount is
     * in the way gives what it can give square to its mount.
     *
     * @param ship the ship
     * @param way the unit direction, on her own axes
     * @return newtons, zero for a ship that has none or none that works
     */
    public double swivelThrustNewtons(ShipKey ship, ModelVector way) {
        Objects.requireNonNull(way, "way");
        double newtons = 0.0;
        for (FeasibleActuator engine : workingSwivels(ship)) {
            double into = Math.min(0.0, way.dot(sampleCache.get(ship).mountOf(engine.descriptor().key())));
            newtons += engine.effectiveMaxThrustNewtons() * Math.sqrt(Math.max(0.0, 1.0 - into * into));
        }
        return newtons;
    }

    /**
     * @param ship the ship
     * @return whether any swivel engine of hers could push at her last solve
     */
    public boolean swivelsWork(ShipKey ship) {
        return !workingSwivels(ship).isEmpty();
    }

    private List<FeasibleActuator> workingSwivels(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        PropulsionSolution solution = solutions.get(ship);
        CachedSamples cached = sampleCache.get(ship);
        if (solution == null || cached == null || cached.swivels().isEmpty()) {
            return List.of();
        }
        return solution.feasibility().feasible().stream()
                .filter(engine -> cached.swivels().contains(engine.descriptor().key())).toList();
    }

    /**
     * In {@code voidcraft:space}, also admits every main engine whose alignment cone admits the hold: the support
     * part of the request, which there is no weight but the Helm's brake on a climb or a sink.
     *
     * <p>Alignment judges the maneuver alone, so that a held Forward keeps the mains while she drifts
     * ({@link AccelerationRequest}). But in space that left a hull's dorsal main engines out of every hold: with no
     * maneuver nothing is admitted, and the USS Tempest, whose only down thrust they are, was braked by one 4 MN
     * thruster against 250,000 tonnes and climbed on at 9.8 m/s through All Stop and Down, live. An engine the
     * maneuver admits is unaffected. Under gravity the support is her weight, and nothing changes: a dorsal main
     * engine's cone never admits an overworld hover's maneuver either, so there she flies as she did without one.
     * The one exception under gravity is a support that points down (ADR-0064 Amendment 1): only a FULL HOVER braking
     * a climb harder than gravity does asks for one, and the engines that push down are admitted for it.
     *
     * <p>A hold below {@link #HOLD_ADMISSION_METRES_PER_SECOND_SQUARED} admits nothing, so a hull at rest does not
     * light and drop those engines on the noise in her velocity.
     *
     * @param reduced the reduction against the maneuver
     * @param samples the samples it was reduced from
     * @param support the support acceleration, on ship axes
     * @param frame the tick's frame, whose dimension says whether there is gravity
     * @return the set, with the engines the hold admits moved from the exclusions to the feasible list
     */
    static ActuatorFeasibility admittedForTheHold(ActuatorFeasibility reduced, List<ActuatorSample> samples,
            ModelVector support, ShipFrame frame) {
        if (support.length() < HOLD_ADMISSION_METRES_PER_SECOND_SQUARED
                || !(FlightEnvironment.of(frame.dimension()) == FlightEnvironment.SPACE
                        || pointsDown(support, frame))
                || !reduced.exclusions().containsValue(ActuatorExclusionReason.ALIGNMENT_EXCLUDED)) {
            return reduced;
        }
        List<FeasibleActuator> feasible = new ArrayList<>(reduced.feasible());
        Map<ComponentKey, ActuatorExclusionReason> exclusions = new LinkedHashMap<>(reduced.exclusions());
        for (ActuatorSample sample : samples) {
            ActuatorDescriptor descriptor = sample.descriptor();
            if (reduced.exclusions().get(descriptor.key()) == ActuatorExclusionReason.ALIGNMENT_EXCLUDED
                    && descriptor.alignment().orElseThrow().admits(support)) {
                exclusions.remove(descriptor.key());
                feasible.add(FeasibleActuator.of(descriptor, sample.healthFraction(), sample.powerFraction()));
            }
        }
        if (exclusions.size() == reduced.exclusions().size()) {
            return reduced;
        }
        feasible.sort(Comparator.comparingLong(actuator -> actuator.descriptor().key().value()));
        return new ActuatorFeasibility(feasible, exclusions);
    }

    /**
     * Whether a support acceleration points below the world's horizontal: under gravity, the Helm's full-power hover
     * asking her to brake a climb harder than gravity does (ADR-0064 Amendment 1). Under gravity a support pointing up
     * is her weight, and nothing about it changes.
     */
    private static boolean pointsDown(ModelVector support, ShipFrame frame) {
        return frame.toWorld(support).y() < -HOLD_ADMISSION_METRES_PER_SECOND_SQUARED;
    }

    /** The least hold, in m/s^2, that admits a main engine for it ({@link #admittedForTheHold}). */
    static final double HOLD_ADMISSION_METRES_PER_SECOND_SQUARED = 0.01;

    /**
     * The least cosine between an actuator's thrust and the support direction for it to count as
     * lift: 45 degrees. A main engine on a hull pitched ten degrees nose-up has a sine-of-ten
     * component along world-up, and counting it made All Stop burn it at {@code m·g·sin 10°} — an
     * unrequested horizontal push on a hull with no lift at all.
     */
    static final double SUPPORT_CONE_COSINE = Math.cos(Math.toRadians(45.0));

    /**
     * Whether any actuator the allocator may use this tick pushes within {@link #SUPPORT_CONE_COSINE}
     * of the support direction, so weight support is something the hull can actually be asked for.
     */
    static boolean canSupport(ActuatorFeasibility feasibility, ModelVector support) {
        double length = support.length();
        if (length == 0.0) {
            return false;
        }
        for (FeasibleActuator actuator : feasibility.feasible()) {
            ModelVector direction = actuator.descriptor().thrustDirection();
            if (direction.dot(support) >= SUPPORT_CONE_COSINE * direction.length() * length) {
                return true;
            }
        }
        return false;
    }

    /**
     * Commits materially changed demand throttles back to actuator extensions.
     *
     * <p>Bounded by the actuator count of ships solved this tick; a throttle within
     * {@link #DEMAND_COMMIT_EPSILON} of what the component already carries is not rewritten, so a
     * steady cruise commits nothing.
     *
     * @param tick the committing tick
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commitDemands(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        for (PropulsionSolution solution : List.copyOf(solutions.values())) {
            probe.enter(solution.ship(), TickWork.PROPULSION);
            try {
                if (!solution.tick().equals(tick)) {
                    continue;
                }
                ShipKey key = solution.ship().ship();
                for (ActuatorCommand command : solution.allocation().commands()) {
                    commitDemand(key, command.key(), command.throttle(), tick);
                }
                // An excluded actuator was commanded nothing, and its persisted demand must say so:
                // a review found a destroyed thruster carrying its last live throttle across a
                // restart, which is a thrust picture the ship no longer has.
                for (ComponentKey excluded : solution.feasibility().exclusions().keySet()) {
                    commitDemand(key, excluded, 0.0, tick);
                }
            } finally {
                probe.leave();
            }
        }
    }

    private void commitDemand(ShipKey ship, ComponentKey actuator, double throttle, TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(actuator, ship);
        if (!found.isAvailable()) {
            return;
        }
        ComponentRecord record = found.orElseThrow();
        if (record.extension().isEmpty()
                || !(record.extension().get() instanceof ThrusterExtension extension)) {
            return;
        }
        if (Math.abs(extension.demandThrottle() - throttle) <= DEMAND_COMMIT_EPSILON) {
            return;
        }
        components.update(
                record.key(),
                ship,
                record.revision(),
                record.health(),
                record.operatingState(),
                Optional.of(extension.withDemand(throttle)),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
    }

    /**
     * Publishes exactly one actuator frame per active ship: this tick's achieved wrench plus this
     * tick's external wrench, each or both zero when it is not fresh.
     *
     * <p>The two halves are checked for freshness independently and the same way: a propulsion
     * solution stamped with another tick or incarnation contributes nothing, and so does an external
     * wrench ({@link ExternalWrenchSource.ExternalWrench#freshFor}). A ship being towed with no
     * actuators of its own therefore publishes the tow and nothing else, and a tow whose source
     * stopped solving publishes nothing.
     *
     * @param port the physics port
     * @param directory the active set
     * @param tick the publishing tick
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void publish(ShipPhysicsPort port, ShipDirectory directory, TickStamp tick) {
        Objects.requireNonNull(port, "port");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(tick, "tick");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.PROPULSION);
            try {
                ShipKey key = ship.ship();
                PropulsionSolution solution = solutions.get(key);
                boolean fresh = solution != null
                        && solution.tick().equals(tick)
                        && solution.ship().equals(ship);
                Wrench achieved = fresh ? solution.allocation().achieved() : Wrench.ZERO;
                Wrench externalWrench = external.externalWrench(ship, tick)
                        .filter(stamped -> stamped.freshFor(ship, tick))
                        .map(ExternalWrenchSource.ExternalWrench::wrench)
                        .orElse(Wrench.ZERO);
                if (externalWrench.equals(Wrench.ZERO)) {
                    publishedExternal.remove(key);
                } else {
                    publishedExternal.put(key, externalWrench);
                }
                Wrench wrench = achieved.plus(externalWrench);
                ActuatorGeneration generation = fresh
                        ? solution.generation()
                        : generations.getOrDefault(key, ActuatorGeneration.INITIAL);
                long version = frameVersions.merge(key, 1L, Long::sum);
                Wrench impulse = impulses.externalWrench(ship, tick)
                        .filter(stamped -> stamped.freshFor(ship, tick))
                        .map(ExternalWrenchSource.ExternalWrench::wrench)
                        .orElse(Wrench.ZERO);
                ActuatorFrame frame = new ActuatorFrame(ship, version, tick, generation, wrench, impulse);
                // Retained so the published half of the flight chain is observable. One immutable
                // frame per active ship, replaced each tick and dropped on retirement, which is the
                // same boundedness frameVersions already has. Without it a developer could see the
                // achieved wrench and the physics thread's consumed wrench but had no way to tell
                // whether P10 published what P6 solved.
                publishedFrames.put(key, frame);
                port.publish(frame);
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * The last actuator frame P10 published for a ship.
     *
     * @param ship the ship
     * @return the frame, empty when nothing has been published for it this process
     */
    public Optional<ActuatorFrame> lastPublishedFrame(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Optional.ofNullable(publishedFrames.get(ship));
    }

    /**
     * The external part of the last frame P10 published for a ship: what {@code inspect flight}
     * prints as line 4b, between the achieved wrench (4) and the published frame (5).
     *
     * @param ship the ship
     * @return the fresh external wrench folded into the last frame, empty when there was none
     */
    public Optional<Wrench> lastPublishedExternal(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Optional.ofNullable(publishedExternal.get(ship));
    }

    /**
     * The latest committed solution for a ship, if any this process.
     *
     * @param ship the ship
     * @return the solution
     */
    public Optional<PropulsionSolution> solutionOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Optional.ofNullable(solutions.get(ship));
    }

    /**
     * The stored demand for a ship, defaulting to zero.
     *
     * @param ship the ship
     * @return the demanded accelerations
     */
    public AccelerationRequest requestOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return requests.getOrDefault(ship, AccelerationRequest.ZERO);
    }

    /**
     * The current actuator-set generation for a ship.
     *
     * @param ship the ship
     * @return the generation, {@code INITIAL} before any set change
     */
    public ActuatorGeneration generationOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return generations.getOrDefault(ship, ActuatorGeneration.INITIAL);
    }

    /**
     * Why the last solve for a ship failed, when it did.
     *
     * @param ship the ship
     * @return the fault, empty when the last solve succeeded
     */
    public Optional<PropulsionFault> lastSolveFault(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Optional.ofNullable(lastSolveFaults.get(ship));
    }

    /**
     * Marks a ship's actuator set dirty and advances its generation when an actuator changed.
     *
     * <p>A demand-only update — same placement, health, operating state, and same extension
     * apart from the committed throttle — is deliberately ignored; see the class comment.
     *
     * @param event the committed component event
     */
    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Registered registered) {
            markIfActuator(registered.record());
        } else if (event instanceof ComponentEvent.Removed removed) {
            markIfActuator(removed.record());
        } else if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            markIfActuator(transferred.before());
            markIfActuator(transferred.after());
        } else if (event instanceof ComponentEvent.Updated updated) {
            if (isActuator(updated.after()) && feasibilityChanged(updated.before(), updated.after())) {
                markDirty(updated.after().ship());
            }
        }
    }

    /**
     * Tracks incarnations, drops per-incarnation state on the lifecycle fence, and forgets
     * retired ships. Does not call the Ship API.
     *
     * @param transition the observed movement
     */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        if (transition.runsLifecycleFence()) {
            views.remove(key);
            solutions.remove(key);
            requests.remove(key);
            markDirty(key);
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            liveHandles.remove(key);
            views.remove(key);
            requests.remove(key);
            sampleCache.remove(key);
            nozzles.remove(key);
            dirtySets.remove(key);
            generations.remove(key);
            solutions.remove(key);
            lastSolveFaults.remove(key);
            frameVersions.remove(key);
            publishedFrames.remove(key);
            publishedExternal.remove(key);
            journalSequences.remove(key);
            lastJournaled.remove(key);
        }
    }

    /**
     * The active set in ascending key order.
     *
     * <p>{@code activeShips()} is a salted-iteration set, so per-ship work driven straight off it
     * would solve, publish, and journal in an order that differs per JVM run. Per-ship results
     * are independent either way; sorting makes the cross-ship interleaving reproducible too.
     */
    private static List<ShipHandle> activeInKeyOrder(ShipDirectory directory) {
        List<ShipHandle> ships = new ArrayList<>(directory.activeShips());
        ships.sort(Comparator.comparingLong(ship -> ship.ship().value()));
        return ships;
    }

    /**
     * Adopts a handle only when it is new or strictly newer, so no caller can regress the epoch.
     */
    private void observeHandle(ShipHandle ship) {
        ShipHandle known = liveHandles.get(ship.ship());
        if (known == null || ship.epoch().isAfter(known.epoch())) {
            liveHandles.put(ship.ship(), ship);
        }
    }

    private PropulsionResult<ShipHandle> requireLive(ShipHandle ship) {
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return PropulsionResult.unavailable(
                    PropulsionFault.of(PropulsionFaultCode.SHIP_UNKNOWN, ship));
        }
        if (!live.equals(ship)) {
            return PropulsionResult.unavailable(
                    PropulsionFault.of(PropulsionFaultCode.EPOCH_SUPERSEDED, ship));
        }
        return PropulsionResult.of(live);
    }

    private List<ActuatorSample> samplesOf(ShipKey key) {
        CachedSamples cached = sampleCache.get(key);
        double boost = enginesFactor(key);
        if (cached != null && cached.boost() != boost) {
            // The Helm moved her engines' share: her actuators' capability changed, as a component's would.
            markDirty(key);
        }
        if (cached != null && !dirtySets.contains(key)) {
            return cached.samples();
        }
        List<ActuatorSample> samples = readOnlySamplesOf(key);
        sampleCache.put(key, new CachedSamples(samples, boost, swivelsOf(key)));
        dirtySets.remove(key);
        return samples;
    }

    private Set<ComponentKey> swivelsOf(ShipKey key) {
        Set<ComponentKey> swivels = new LinkedHashSet<>();
        for (ComponentRecord record : components.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR)) {
            if (record.typeId().equals(ThrusterTypes.SWIVEL_ENGINE)) {
                swivels.add(record.key());
            }
        }
        return Set.copyOf(swivels);
    }

    /** A fresh committed actuator snapshot without touching solve caches or generations. */
    public List<ActuatorSample> readOnlySamplesOf(ShipKey key) {
        double factor = enginesFactor(key);
        List<ComponentRecord> records =
                components.byCapability(key, ThrusterTypes.PROPULSION_ACTUATOR);
        List<ActuatorSample> samples = new ArrayList<>(records.size());
        for (ComponentRecord record : records) {
            if (record.extension().isEmpty()
                    || !(record.extension().get() instanceof ThrusterExtension extension)) {
                // A component claiming the capability without the extension cannot happen through
                // the descriptors this issue registers; skipping is containment, not policy.
                continue;
            }
            double scale = ThrusterTypes.enginePipScale(record.typeId(), factor);
            samples.add(new ActuatorSample(
                    ActuatorDescriptor.of(
                            record.key(),
                            classOf(extension),
                            record.placement().modelCentre(),
                            record.placement().forward(),
                            scale == 1.0 ? extension.maxThrustNewtons() : extension.maxThrustNewtons() * scale,
                            extension.alignment()),
                    record.operatingState(),
                    healthFractionOf(record),
                    extension.controlState(),
                    extension.powerFraction()));
        }
        return List.copyOf(samples);
    }

    private void markIfActuator(ComponentRecord record) {
        if (isActuator(record)) {
            markDirty(record.ship());
        }
    }

    private boolean isActuator(ComponentRecord record) {
        return ThrusterTypes.isActuatorType(record.typeId());
    }

    private void markDirty(ShipKey ship) {
        if (dirtySets.add(ship)) {
            generations.merge(ship, ActuatorGeneration.INITIAL.next(), (old, ignored) -> old.next());
        }
    }

    private static boolean feasibilityChanged(ComponentRecord before, ComponentRecord after) {
        if (!before.placement().equals(after.placement())
                || !before.health().equals(after.health())
                || before.operatingState() != after.operatingState()) {
            return true;
        }
        Optional<ThrusterExtension> beforeExtension = thrusterExtensionOf(before);
        Optional<ThrusterExtension> afterExtension = thrusterExtensionOf(after);
        if (beforeExtension.isEmpty() || afterExtension.isEmpty()) {
            return !beforeExtension.equals(afterExtension);
        }
        // Demand is the one field a write-back changes; compare everything else.
        return !beforeExtension.get().withDemand(0.0).equals(afterExtension.get().withDemand(0.0));
    }

    private static Optional<ThrusterExtension> thrusterExtensionOf(ComponentRecord record) {
        return record.extension()
                .filter(extension -> extension instanceof ThrusterExtension)
                .map(extension -> (ThrusterExtension) extension);
    }

    private static ActuatorClass classOf(ThrusterExtension extension) {
        // A lift engine is a main engine's family (thrust, plume) without the alignment cone.
        return extension.typeId().equals(ThrusterTypes.MAIN_ENGINE)
                        || extension.typeId().equals(ThrusterTypes.LIFT_ENGINE)
                        || extension.typeId().equals(ThrusterTypes.SWIVEL_ENGINE)
                ? ActuatorClass.MAIN_ENGINE
                : ActuatorClass.MANEUVERING_THRUSTER;
    }

    private static double healthFractionOf(ComponentRecord record) {
        return record.health().current() / (double) record.health().maximum();
    }

    private void journalTransition(PropulsionSolution solution) {
        if (journal.isEmpty()) {
            return;
        }
        ShipKey key = solution.ship().ship();
        JournalKey now = new JournalKey(
                solution.allocation().outcome(), solution.generation().value());
        if (now.equals(lastJournaled.get(key))) {
            return;
        }
        lastJournaled.put(key, now);
        long sequence = journalSequences.merge(key, 1L, Long::sum);
        journal.get().append(new BoundedCausalJournal.Draft(
                key,
                solution.tick(),
                CausalKind.PROPULSION_ALLOCATION,
                "propulsion:solve",
                InvalidationTopic.PROPULSION_STATE,
                Optional.empty(),
                Optional.empty(),
                0L,
                sequence,
                new CausalOutcome.PropulsionAllocation(
                        solution.allocation().outcome(),
                        solution.feasibility().feasible().size(),
                        solution.feasibility().exclusions().size(),
                        solution.allocation().saturatedKeys().size(),
                        solution.generation().value()),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                severityOf(solution)));
    }

    private static CausalSeverity severityOf(PropulsionSolution solution) {
        return switch (solution.allocation().outcome()) {
            case ACHIEVED -> CausalSeverity.INFO;
            case SATURATED, INFEASIBLE -> CausalSeverity.WARNING;
        };
    }

    private record CachedSamples(List<ActuatorSample> samples, double boost, Set<ComponentKey> swivels) {

        private ModelVector mountOf(ComponentKey engine) {
            for (ActuatorSample sample : samples) {
                if (sample.descriptor().key().equals(engine)) {
                    return sample.descriptor().thrustDirection();
                }
            }
            return ModelVector.ZERO;
        }
    }

    private record BoundView(ShipHandle handle, ShipKinematics kinematics) {
    }

    private record JournalKey(AllocationOutcome outcome, long generation) {
    }
}
