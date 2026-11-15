package dev.voidcraft.domain.power;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMath;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTick;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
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
import java.util.function.Predicate;

/**
 * Authoritative Issue #17 reactor, heat, coolant, and overload behavior.
 *
 * <p>Runs in P5 immediately after the allocation solve, reading the published view and the
 * allocation result only — never the live graph. As the {@link GenerationGovernor} it hands the
 * allocator each generator's ramped ceiling, then advances every reactor's heat and coolant by
 * the exact ADR-0017 D3 identity, integrates overload stress per breaker, and queues protective
 * trips and damage. Queued consequences commit in P8 through the same authoritative paths
 * Engineering commands use — {@link PowerNetworkSystem#setBreaker} and the component registry —
 * bounded per tick by the cascade budget, so a cascade propagates only through real topology
 * changes and the next published view (ADR-0017 D5).
 */
@CalledOn(ThreadRole.GAME)
public final class ReactorThermalSystem
        implements ComponentListener, ShipLifecycleListener, GenerationGovernor {

    private final ComponentRegistry components;
    private final PowerNetworkSystem topology;
    private final PowerAllocationSystem allocation;
    private final ReactorTuning tuning;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, Map<PowerNodeId, ReactorState>> reactors = new LinkedHashMap<>();
    private final Map<ShipKey, Map<PowerNodeId, Integer>> breakerStress = new LinkedHashMap<>();
    private final Map<ShipKey, Map<Long, Integer>> unprotectedTicks = new LinkedHashMap<>();
    private final Map<ShipKey, Set<PowerNodeId>> pendingFlush = new LinkedHashMap<>();
    private final Map<ShipKey, List<QueuedTrip>> queuedTrips = new LinkedHashMap<>();
    private final Map<ShipKey, List<QueuedDamage>> queuedDamage = new LinkedHashMap<>();
    private final Map<ShipKey, ReactorThermalView> last = new LinkedHashMap<>();
    /** Each ship's generators and breakers, rebuilt only when its published topology changes (#279). */
    private final Map<ShipKey, PowerAllocator.Index> indexes = new LinkedHashMap<>();
    private final Map<ShipKey, Map<PowerNodeId, ReactorJournalKey>> lastJournaled =
            new LinkedHashMap<>();
    private final Map<ShipKey, Long> journalSequences = new LinkedHashMap<>();
    private final Set<ShipKey> persistDirty = new LinkedHashSet<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    private final Map<ShipKey, ReactorPersistState> pendingInstall = new LinkedHashMap<>();
    private final Map<ShipKey, Long> persistVersions = new LinkedHashMap<>();
    private long nextPersistVersion = 1;

    /**
     * @param components the registry generator, conduit, and breaker components live in
     * @param topology the authoritative power topology trips commit through
     * @param allocation the P5 solver whose last view supplies utilized watts
     * @param tuning the balance configuration
     * @param journal causal journal for material thermal and overload transitions
     */
    public ReactorThermalSystem(
            ComponentRegistry components,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            ReactorTuning tuning,
            Optional<BoundedCausalJournal> journal) {
        this.components = Objects.requireNonNull(components, "components");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    @Override
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Map<PowerNodeId, Integer> generationCeilings(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Map<PowerNodeId, ReactorState> states = reactors.get(ship);
        if (states == null || states.isEmpty()) {
            return Map.of();
        }
        Map<PowerNodeId, Integer> ceilings = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, ReactorState> entry : states.entrySet()) {
            ceilings.put(entry.getKey(), entry.getValue().ceilingWatts());
        }
        return ceilings;
    }

    /**
     * Advances one admitted ship's reactors, heat, coolant, and overload stress by one tick.
     *
     * <p>Runs after {@link PowerAllocationSystem#solve} so utilized watts are this tick's. A
     * missing published view leaves reactor stocks frozen rather than inventing cooling or load.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the thermal view, empty when the ship is not live
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Optional<ReactorThermalView> step(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.epoch().equals(ship.epoch())) {
            return Optional.empty();
        }
        Optional<PowerPublishedView> publishedView = topology.published(ship.ship());
        if (publishedView.isEmpty()) {
            return Optional.of(last.getOrDefault(
                    ship.ship(), ReactorThermalView.empty(ship.ship())));
        }
        PowerPublishedView published = publishedView.get();
        changedPersistedState(ship.ship());
        PowerAllocator.Index index = indexes.get(ship.ship());
        if (index == null || !index.isFor(published)) {
            index = PowerAllocator.index(published);
            indexes.put(ship.ship(), index);
        }
        PowerAllocationView allocated = allocation.last(ship.ship()).orElse(null);
        Map<PowerNodeId, ReactorState> states =
                reactors.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>());
        adoptDiscoveredReactors(published, index, states);
        Map<PowerNodeId, Integer> utilized = utilizedPerReactor(published, index, allocated, states);
        Set<PowerNodeId> flushes = pendingFlush.get(ship.ship());
        queuedTrips.remove(ship.ship());
        queuedDamage.remove(ship.ship());

        Map<PowerNodeId, ReactorStatus> statuses = new LinkedHashMap<>();
        List<PowerNodeId> order = new ArrayList<>(states.keySet());
        order.sort(Comparator.comparingLong(PowerNodeId::value));
        for (PowerNodeId node : order) {
            PowerNodeContribution contribution = published.contributions().get(node);
            if (contribution == null) {
                // The flush stays pending: a node momentarily absent from the view must not
                // silently swallow an admitted engineering command.
                continue;
            }
            ReactorState before = states.get(node);
            ReactorProfile profile = profileOf(node, contribution.declaredCapacity());
            boolean flushRequested = flushes != null && flushes.remove(node);
            ReactorTick result = ReactorMath.tick(
                    before,
                    profile,
                    contribution.declaredCapacity(),
                    utilized.getOrDefault(node, 0),
                    flushRequested);
            states.put(node, result.next());
            if (!result.next().equals(before)) {
                persistDirty.add(ship.ship());
            }
            if (result.alarmLevel() == ThermalAlarmLevel.DAMAGING) {
                queuedDamage.computeIfAbsent(ship.ship(), ignored -> new ArrayList<>())
                        .add(new QueuedDamage(
                                new ComponentKey(node.value()),
                                profile.healthDamagePerDamagingTick(),
                                false, 0, 0, 0));
            }
            statuses.put(node, new ReactorStatus(
                    node,
                    result.next(),
                    contribution.declaredCapacity(),
                    utilized.getOrDefault(node, 0),
                    result.requestedWatts(),
                    result.heatIn(),
                    result.heatRemoved(),
                    result.heatFlushed(),
                    result.alarmLevel(),
                    result.alarmCause(),
                    profile,
                    ReactorMath.coolingCapacity(before, profile)));
            journalReactorTransition(ship.ship(), node, result, published, tick);
        }
        if (flushes != null && flushes.isEmpty()) {
            pendingFlush.remove(ship.ship());
        }
        Map<PowerNetworkId, NetworkLoadStatus> networks =
                stepOverload(ship.ship(), published, index, allocated);
        ReactorThermalView view = new ReactorThermalView(
                ship.ship(),
                statuses,
                networks,
                queuedTrips.getOrDefault(ship.ship(), List.of()).size());
        last.put(ship.ship(), view);
        return Optional.of(view);
    }

    /**
     * Commits queued protective trips and damage for one ship, bounded by the cascade budget.
     *
     * <p>Trips go through {@link PowerNetworkSystem#setBreaker} — the same authoritative switch
     * path Engineering uses — and damage through the component registry, so consequences flow
     * back as committed events and the next published view (ADR-0017 D5).
     *
     * @param ship the incarnation
     * @param tick the committing tick
     * @return how many trips and damage events committed
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commitQueued(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.epoch().equals(ship.epoch())) {
            return 0;
        }
        int committed = 0;
        List<QueuedTrip> trips = queuedTrips.remove(ship.ship());
        if (trips != null) {
            trips.sort(Comparator
                    .comparingInt((QueuedTrip trip) -> -trip.stress())
                    .thenComparingLong(trip -> trip.breakerNode().value()));
            // The budget counts committed trips: a trip refused by the switch path (the
            // breaker vanished or was already handled) does not waste a cascade slot.
            int committedTrips = 0;
            for (QueuedTrip trip : trips) {
                if (committedTrips >= tuning.cascadeTripBudgetPerTick()) {
                    break;
                }
                PowerResult<Integer> switched = topology.setBreaker(
                        live, trip.breaker(), false, tick);
                if (switched.isAvailable()) {
                    committedTrips++;
                    committed++;
                    journalOverload(ship.ship(), true, trip.loadWatts(), trip.ratingWatts(),
                            trip.stress(), Optional.of(trip.breaker()), tick);
                }
            }
        }
        List<QueuedDamage> damage = queuedDamage.remove(ship.ship());
        if (damage != null) {
            for (QueuedDamage entry : damage) {
                if (applyDamage(ship.ship(), entry, tick)) {
                    committed++;
                    if (entry.overload()) {
                        journalOverload(ship.ship(), false, entry.loadWatts(),
                                entry.ratingWatts(), entry.stress(),
                                Optional.of(entry.component()), tick);
                    }
                }
            }
        }
        return committed;
    }

    /**
     * The most recent thermal view for a ship.
     *
     * @param ship the ship
     * @return empty when the ship has never been stepped this process
     */
    public Optional<ReactorThermalView> last(ShipKey ship) {
        return Optional.ofNullable(last.get(Objects.requireNonNull(ship, "ship")));
    }

    /** The balance configuration this system runs. */
    public ReactorTuning tuning() {
        return tuning;
    }

    /**
     * Emergency shutdown of one reactor.
     *
     * @param ship the incarnation
     * @param reactor the generator component
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> scram(ShipHandle ship, ComponentKey reactor) {
        return mutateReactor(ship, reactor, (state, profile) ->
                PowerResult.of(ReactorMath.scram(state, profile)));
    }

    /**
     * Orderly shutdown: ramp to zero, then park.
     *
     * @param ship the incarnation
     * @param reactor the generator component
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> shutdown(ShipHandle ship, ComponentKey reactor) {
        return mutateReactor(ship, reactor, (state, profile) ->
                PowerResult.of(ReactorMath.shutdown(state)));
    }

    /**
     * Begins the restart sequence of a parked, cool reactor.
     *
     * @param ship the incarnation
     * @param reactor the generator component
     * @return the new mode, or {@link PowerFaultCode#RESTART_BLOCKED}
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> restart(ShipHandle ship, ComponentKey reactor) {
        return mutateReactor(ship, reactor, (state, profile) -> {
            if (ReactorMath.restartBlocked(state, profile)) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.RESTART_BLOCKED, ship, reactor));
            }
            return PowerResult.of(ReactorMath.restart(state, profile));
        });
    }

    /**
     * Commands one reactor's output target.
     *
     * @param ship the incarnation
     * @param reactor the generator component
     * @param targetWatts the commanded watts, or {@link ReactorState#TARGET_AUTO}
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> setTarget(
            ShipHandle ship, ComponentKey reactor, int targetWatts) {
        // A malformed client payload must refuse with a named fault, never throw through the
        // command gate onto the server thread.
        if (targetWatts < ReactorState.TARGET_AUTO) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.INVALID_TARGET, ship, reactor));
        }
        return mutateReactor(ship, reactor, (state, profile) ->
                PowerResult.of(state.withTarget(targetWatts)));
    }

    /**
     * Requests a coolant flush at the next thermal step.
     *
     * @param ship the incarnation
     * @param reactor the generator component
     * @return the new mode, or a named fault; refused when coolant is below the flush cost
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> flushCoolant(ShipHandle ship, ComponentKey reactor) {
        return mutateReactor(ship, reactor, (state, profile) -> {
            if (state.coolant() < profile.flushCoolantCost()) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.FLUSH_UNAVAILABLE, ship, reactor));
            }
            pendingFlush.computeIfAbsent(ship.ship(), ignored -> new LinkedHashSet<>())
                    .add(PowerNodeId.ofComponent(reactor));
            return PowerResult.of(state);
        });
    }

    /**
     * SERVER-origin fault injection: sets one reactor's cooling-path damage.
     *
     * @param ship the incarnation
     * @param reactor the generator component
     * @param permille 0 intact through 1000 severed
     * @return the new mode, or a named fault
     */
    @CalledIn({TickPhase.P3_INGEST_COMMANDS, TickPhase.P8_COMMIT})
    public PowerResult<ReactorMode> injectCoolingDamage(
            ShipHandle ship, ComponentKey reactor, int permille) {
        if (permille < 0 || permille > 1000) {
            throw new IllegalArgumentException(
                    "cooling damage must be in [0, 1000], got " + permille);
        }
        return mutateReactor(ship, reactor, (state, profile) ->
                PowerResult.of(state.withCoolingDamage(permille)));
    }

    /** Raises cooling-path damage from an authoritative combat outcome without healing old damage. */
    @CalledIn(TickPhase.P8_COMMIT)
    public PowerResult<ReactorMode> damageCooling(
            ShipHandle ship, ComponentKey reactor, int permille) {
        if (permille < 0 || permille > 1000) {
            throw new IllegalArgumentException(
                    "cooling damage must be in [0, 1000], got " + permille);
        }
        return mutateReactor(ship, reactor, (state, profile) ->
                PowerResult.of(state.withCoolingDamage(Math.max(state.coolingDamagePermille(), permille))));
    }

    /** Whether a reactor's retained cooling-path fault still needs physical repair. */
    public boolean coolingDamaged(ShipHandle ship, ComponentKey reactor) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(reactor, "reactor");
        ReactorState state = reactors.getOrDefault(ship.ship(), Map.of())
                .get(PowerNodeId.ofComponent(reactor));
        return state != null && state.coolingDamagePermille() > 0;
    }

    /** Clears cooling-path damage in P8; normal P5 thermal solve publishes the restored outcome. */
    @CalledIn(TickPhase.P8_COMMIT)
    public PowerResult<ReactorMode> repairCooling(ShipHandle ship, ComponentKey reactor) {
        return injectCoolingDamage(ship, reactor, 0);
    }

    /**
     * Stages durable reactor state for adoption when the ship is admitted.
     *
     * @param state the persisted snapshot
     */
    public void install(ReactorPersistState state) {
        Objects.requireNonNull(state, "state");
        pendingInstall.put(state.ship(), state);
        retiredShips.remove(state.ship());
        if (liveHandles.containsKey(state.ship())) {
            adopt(state);
        }
    }

    /**
     * Drops staged and live reactor state for a ship.
     *
     * @param ship the ship
     */
    public void uninstall(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        pendingInstall.remove(ship);
        drop(ship);
    }

    /**
     * Opens a constant-work cursor only for initialized, settled live stocks. Check this before a lifecycle fence
     * too: a fence cancels queued commands, which must never be mistaken for proof that no accepted intent existed.
     * The caller holds the lifecycle fence during capture and shares one per-tick allowance across participants.
     */
    public Optional<ReactorCapture> captureForPersist(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShipHandle handle = liveHandles.get(ship);
        if (handle == null || !checkpointSettled(ship)) { return Optional.empty(); }
        long version = persistVersions.getOrDefault(ship, 0L);
        return Optional.of(new ReactorCapture(ship, reactors.get(ship), breakerStress.get(ship),
                unprotectedTicks.get(ship), () -> handle.equals(liveHandles.get(ship))
                        && persistVersions.getOrDefault(ship, 0L) == version && checkpointSettled(ship)));
    }

    private boolean checkpointSettled(ShipKey ship) {
        return reactors.containsKey(ship) && breakerStress.containsKey(ship) && unprotectedTicks.containsKey(ship)
                && !pendingInstall.containsKey(ship) && pendingFlush.getOrDefault(ship, Set.of()).isEmpty()
                && queuedTrips.getOrDefault(ship, List.of()).isEmpty()
                && queuedDamage.getOrDefault(ship, List.of()).isEmpty();
    }

    /**
     * Dirty reactor snapshots waiting to be written.
     *
     * @return per-ship durable state
     */
    public List<ReactorPersistState> snapshotDirty() {
        return snapshotDirty(ship -> true);
    }

    /** Applies writer ownership before copying any live state for a ship. */
    public List<ReactorPersistState> snapshotDirty(Predicate<ShipKey> allowed) {
        Objects.requireNonNull(allowed, "allowed");
        List<ReactorPersistState> snapshots = new ArrayList<>();
        for (ShipKey ship : persistDirty) {
            if (!allowed.test(ship)) { continue; }
            snapshots.add(new ReactorPersistState(
                    ship,
                    reactors.getOrDefault(ship, Map.of()),
                    breakerStress.getOrDefault(ship, Map.of()),
                    unprotectedTicks.getOrDefault(ship, Map.of())));
        }
        return List.copyOf(snapshots);
    }

    /**
     * Clears dirty flags for snapshots that were written.
     *
     * @param written the captures that landed
     */
    public void acknowledge(List<ReactorPersistState> written) {
        Objects.requireNonNull(written, "written");
        for (ReactorPersistState state : written) {
            persistDirty.remove(state.ship());
        }
    }

    /** Ships whose reactor files should be deleted. */
    public Set<ShipKey> retired() {
        return Set.copyOf(retiredShips);
    }

    /**
     * Forgets retirement markers after the files were deleted.
     *
     * @param ships the retired ships
     */
    public void acknowledgeRetirement(Set<ShipKey> ships) {
        Objects.requireNonNull(ships, "ships");
        retiredShips.removeAll(ships);
    }

    @Override
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Removed removed) {
            ShipKey ship = removed.record().ship();
            changedPersistedState(ship);
            PowerNodeId node = PowerNodeId.ofComponent(removed.record().key());
            // Removal dirties the ship: an un-persisted deletion would resurrect the dead
            // reactor's heat and mode after a restart, and a rebuilt generator reusing the
            // node id would inherit them.
            boolean droppedReactor = removeNode(reactors.get(ship), node);
            boolean droppedStress = removeNode(breakerStress.get(ship), node);
            if (droppedReactor || droppedStress) {
                persistDirty.add(ship);
            }
            removeNode(lastJournaled.get(ship), node);
        } else if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            changedPersistedState(transferred.before().ship());
            changedPersistedState(transferred.after().ship());
            PowerNodeId node = PowerNodeId.ofComponent(transferred.after().key());
            migrate(reactors, transferred.before().ship(), transferred.after().ship(), node);
            migrate(breakerStress, transferred.before().ship(), transferred.after().ship(), node);
            persistDirty.add(transferred.before().ship());
            persistDirty.add(transferred.after().ship());
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        if (transition.to() == ShipLifecycleState.ACTIVE
                || transition.to() == ShipLifecycleState.DISCOVERED) {
            ReactorPersistState pending = pendingInstall.remove(key);
            if (pending != null) {
                adopt(pending);
            }
        }
        if (transition.runsLifecycleFence()) {
            last.remove(key);
            pendingFlush.remove(key);
            queuedTrips.remove(key);
            queuedDamage.remove(key);
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            drop(key);
            liveHandles.remove(key);
            persistVersions.remove(key);
            retiredShips.add(key);
        }
    }

    private void adoptDiscoveredReactors(
            PowerPublishedView published, PowerAllocator.Index index, Map<PowerNodeId, ReactorState> states) {
        for (PowerNodeId generator : index.generators()) {
            PowerNodeContribution contribution = published.contributions().get(generator);
            states.computeIfAbsent(generator, node -> ReactorState.initialRunning(
                    contribution.declaredCapacity(),
                    profileOf(node, contribution.declaredCapacity())));
        }
    }

    /**
     * The profile one generator node runs: its declared capacity decides it for a standard
     * generator, as ADR-0017 D1 always has, and its class decides it for a light or capital core
     * (Issue #271, {@link ReactorTuning#profileFor(int, ComponentGrade)}). A node whose component
     * the registry no longer holds is read as standard, which is what it was before classes.
     *
     * @param node the generator's power node
     * @param declared its declared capacity
     * @return the profile
     */
    private ReactorProfile profileOf(PowerNodeId node, int declared) {
        ComponentGrade grade = components.get(new ComponentKey(node.value()))
                .value()
                .map(ComponentRecord::grade)
                .orElse(ComponentGrade.STANDARD);
        return tuning.profileFor(declared, grade);
    }

    private Map<PowerNodeId, Integer> utilizedPerReactor(
            PowerPublishedView published,
            PowerAllocator.Index index,
            PowerAllocationView allocated,
            Map<PowerNodeId, ReactorState> states) {
        Map<PowerNodeId, Integer> utilized = new LinkedHashMap<>();
        if (allocated == null) {
            return utilized;
        }
        for (Map.Entry<PowerNetworkId, List<PowerNodeId>> entry
                : published.members().entrySet()) {
            PowerNetworkFlow flow = allocated.flow(entry.getKey()).orElse(null);
            if (flow == null) {
                continue;
            }
            int utilizedTotal = flow.generation() - flow.unused();
            if (utilizedTotal < 0) {
                utilizedTotal = 0;
            }
            Map<PowerNodeId, Integer> effective = new LinkedHashMap<>();
            // Only a network's sources can be reactors; its conduits are not read (Issue #279).
            for (PowerNodeId node : index.sources(entry.getKey())) {
                PowerNodeContribution contribution = published.contributions().get(node);
                ReactorState state = states.get(node);
                if (contribution == null
                        || contribution.role() != PowerNodeRole.GENERATOR
                        || state == null) {
                    continue;
                }
                effective.put(node, Math.min(
                        contribution.declaredCapacity(), state.ceilingWatts()));
            }
            utilized.putAll(ReactorMath.meritOrderUtilized(effective, utilizedTotal));
        }
        return utilized;
    }

    private Map<PowerNetworkId, NetworkLoadStatus> stepOverload(
            ShipKey ship, PowerPublishedView published, PowerAllocator.Index index, PowerAllocationView allocated) {
        Map<PowerNetworkId, NetworkLoadStatus> statuses = new LinkedHashMap<>();
        Map<PowerNodeId, Integer> stress =
                breakerStress.computeIfAbsent(ship, ignored -> new LinkedHashMap<>());
        Map<Long, Integer> unprotected =
                unprotectedTicks.computeIfAbsent(ship, ignored -> new LinkedHashMap<>());
        List<PowerNetworkId> order = new ArrayList<>(published.members().keySet());
        order.sort(Comparator.comparingLong(PowerNetworkId::value));
        Set<Long> liveNetworks = new LinkedHashSet<>();
        for (PowerNetworkId network : order) {
            liveNetworks.add(network.value());
            PowerNetworkAggregates aggregates = published.aggregates().get(network);
            boolean evaluated = OverloadMath.overloadEvaluated(
                    aggregates.conduitCount(), aggregates.breakerCount());
            int rating = OverloadMath.networkRating(
                    aggregates.conduitCount(), aggregates.breakerCount(), tuning);
            PowerNetworkFlow flow = allocated == null
                    ? null
                    : allocated.flow(network).orElse(null);
            int load = flow == null
                    ? 0
                    : Math.addExact(flow.consumption(), flow.storageCharge());
            boolean overloaded = evaluated && load > rating;
            int maxStress = 0;
            for (PowerNodeId member : index.breakers(network)) {
                Integer previous = stress.get(member);
                int next = evaluated
                        ? OverloadMath.stepStress(
                                previous == null ? 0 : previous, load, rating, tuning)
                        : 0;
                if (next == 0) {
                    if (stress.remove(member) != null) {
                        persistDirty.add(ship);
                    }
                } else if (previous == null || previous != next) {
                    stress.put(member, next);
                    persistDirty.add(ship);
                }
                maxStress = Math.max(maxStress, next);
                if (next >= tuning.breakerTripStress()) {
                    queueTrip(ship, member, load, rating, next);
                }
            }
            if (overloaded && aggregates.breakerCount() == 0) {
                int ticks = unprotected.merge(network.value(), 1, Integer::sum);
                persistDirty.add(ship);
                if (ticks >= tuning.unprotectedOverloadTicksToDamage()) {
                    unprotected.remove(network.value());
                    queueUnprotectedDamage(ship, published, network, load, rating);
                }
            } else if (unprotected.remove(network.value()) != null) {
                persistDirty.add(ship);
            }
            statuses.put(network, new NetworkLoadStatus(
                    network, load, rating, evaluated, overloaded, maxStress));
        }
        if (unprotected.keySet().retainAll(liveNetworks)) {
            persistDirty.add(ship);
        }
        return statuses;
    }

    private void queueTrip(ShipKey ship, PowerNodeId breakerNode, int load, int rating, int stress) {
        ComponentKey key = new ComponentKey(breakerNode.value());
        ComponentResult<ComponentRecord> record = components.get(key, ship);
        if (!record.isAvailable()) {
            return;
        }
        ComponentRecord breaker = record.orElseThrow();
        if (!breaker.typeId().equals(PowerTypes.BREAKER)
                || breaker.extension().isEmpty()
                || !(breaker.extension().get() instanceof PowerLinkExtension extension)
                || !extension.closed()) {
            return;
        }
        queuedTrips.computeIfAbsent(ship, ignored -> new ArrayList<>())
                .add(new QueuedTrip(key, breakerNode, load, rating, stress));
    }

    private void queueUnprotectedDamage(
            ShipKey ship, PowerPublishedView published, PowerNetworkId network,
            int load, int rating) {
        PowerNodeId victim = null;
        for (PowerNodeId member : published.members().get(network)) {
            PowerNodeContribution contribution = published.contributions().get(member);
            if (contribution == null || contribution.role() != PowerNodeRole.CONDUIT) {
                continue;
            }
            if (victim == null || member.value() < victim.value()) {
                victim = member;
            }
        }
        if (victim == null) {
            return;
        }
        queuedDamage.computeIfAbsent(ship, ignored -> new ArrayList<>())
                .add(new QueuedDamage(
                        new ComponentKey(victim.value()),
                        tuning.overloadHealthDamage(),
                        true, load, rating, 0));
    }

    private boolean applyDamage(ShipKey ship, QueuedDamage entry, TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(entry.component(), ship);
        if (!found.isAvailable()) {
            return false;
        }
        ComponentRecord record = found.orElseThrow();
        if (record.operatingState() == ComponentOperatingState.DESTROYED) {
            return false;
        }
        int current = Math.max(0, record.health().current() - entry.amount());
        ComponentHealth health = record.health().withCurrent(current);
        ComponentOperatingState state = current == 0
                ? ComponentOperatingState.INOPERATIVE
                : record.operatingState();
        return components.update(
                record.key(),
                ship,
                record.revision(),
                health,
                state,
                record.extension(),
                ComponentCause.DAMAGE,
                tick).isAvailable();
    }

    private interface ReactorMutation {
        PowerResult<ReactorState> apply(ReactorState state, ReactorProfile profile);
    }

    private PowerResult<ReactorMode> mutateReactor(
            ShipHandle ship, ComponentKey reactor, ReactorMutation mutation) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(reactor, "reactor");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.SHIP_UNKNOWN, ship));
        }
        if (!live.epoch().equals(ship.epoch())) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.EPOCH_SUPERSEDED, ship));
        }
        ComponentResult<ComponentRecord> lookup = components.get(reactor, ship.ship());
        if (!lookup.isAvailable()) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, ship, reactor));
        }
        ComponentRecord record = lookup.orElseThrow();
        if (!record.typeId().equals(PowerTypes.GENERATOR)) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.NOT_A_REACTOR, ship, reactor));
        }
        int declared = record.extension()
                .filter(extension -> extension instanceof PowerLinkExtension)
                .map(extension -> ((PowerLinkExtension) extension).declaredCapacity())
                .orElse(0);
        ReactorProfile profile = tuning.profileFor(declared, record.grade());
        PowerNodeId node = PowerNodeId.ofComponent(reactor);
        changedPersistedState(ship.ship());
        Map<PowerNodeId, ReactorState> states =
                reactors.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>());
        ReactorState state = states.computeIfAbsent(
                node, ignored -> ReactorState.initialRunning(declared, profile));
        PowerResult<ReactorState> mutated = mutation.apply(state, profile);
        if (!mutated.isAvailable()) {
            return PowerResult.unavailable(mutated.fault().orElseThrow());
        }
        ReactorState next = mutated.orElseThrow();
        if (!next.equals(state)) {
            states.put(node, next);
            persistDirty.add(ship.ship());
        }
        return PowerResult.of(next.mode());
    }

    private void journalReactorTransition(
            ShipKey ship, PowerNodeId node, ReactorTick result,
            PowerPublishedView published, TickStamp tick) {
        if (journal.isEmpty()) {
            return;
        }
        ReactorJournalKey now = new ReactorJournalKey(
                result.next().mode(), result.alarmLevel(), result.alarmCause());
        Map<PowerNodeId, ReactorJournalKey> byNode =
                lastJournaled.computeIfAbsent(ship, ignored -> new LinkedHashMap<>());
        if (now.equals(byNode.get(node))) {
            return;
        }
        byNode.put(node, now);
        long sequence = journalSequences.merge(ship, 1L, Long::sum);
        CausalSeverity severity = result.alarmLevel() == ThermalAlarmLevel.NOMINAL
                && result.alarmCause() == ReactorAlarmCause.NONE
                ? CausalSeverity.INFO
                : CausalSeverity.WARNING;
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.REACTOR_THERMAL,
                "reactor:thermal",
                InvalidationTopic.THERMAL_STATE,
                Optional.empty(),
                Optional.of(new ComponentKey(node.value())),
                published.topologyVersion(),
                published.topologyVersion(),
                new CausalOutcome.ReactorThermal(
                        result.next().mode(),
                        result.alarmLevel(),
                        result.alarmCause(),
                        result.next().heat(),
                        sequence),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                severity));
    }

    private void journalOverload(
            ShipKey ship, boolean tripped, int load, int rating, int stress,
            Optional<ComponentKey> component, TickStamp tick) {
        if (journal.isEmpty()) {
            return;
        }
        long sequence = journalSequences.merge(ship, 1L, Long::sum);
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.POWER_OVERLOAD,
                "power:overload",
                InvalidationTopic.THERMAL_STATE,
                Optional.empty(),
                component,
                0L,
                0L,
                new CausalOutcome.PowerOverload(tripped, load, rating, stress, sequence),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                CausalSeverity.WARNING));
    }

    private void adopt(ReactorPersistState state) {
        changedPersistedState(state.ship());
        reactors.put(state.ship(), new LinkedHashMap<>(state.reactors()));
        breakerStress.put(state.ship(), new LinkedHashMap<>(state.breakerStress()));
        unprotectedTicks.put(state.ship(), new LinkedHashMap<>(state.unprotectedTicks()));
    }

    private void drop(ShipKey ship) {
        changedPersistedState(ship);
        indexes.remove(ship);
        reactors.remove(ship);
        breakerStress.remove(ship);
        unprotectedTicks.remove(ship);
        pendingFlush.remove(ship);
        queuedTrips.remove(ship);
        queuedDamage.remove(ship);
        last.remove(ship);
        lastJournaled.remove(ship);
        journalSequences.remove(ship);
        persistDirty.remove(ship);
        pendingInstall.remove(ship);
    }

    private void changedPersistedState(ShipKey ship) {
        if (!liveHandles.containsKey(ship)) { return; }
        long version = nextPersistVersion;
        nextPersistVersion = Math.addExact(version, 1);
        persistVersions.put(ship, version);
    }

    private static <V> boolean removeNode(Map<PowerNodeId, V> byNode, PowerNodeId node) {
        return byNode != null && byNode.remove(node) != null;
    }

    private static <V> void migrate(
            Map<ShipKey, Map<PowerNodeId, V>> byShip,
            ShipKey source,
            ShipKey target,
            PowerNodeId node) {
        Map<PowerNodeId, V> from = byShip.get(source);
        if (from == null || !from.containsKey(node)) {
            return;
        }
        V value = from.remove(node);
        if (from.isEmpty()) {
            byShip.remove(source);
        }
        byShip.computeIfAbsent(target, ignored -> new LinkedHashMap<>()).put(node, value);
    }

    private record QueuedTrip(
            ComponentKey breaker, PowerNodeId breakerNode, int loadWatts, int ratingWatts,
            int stress) {
    }

    private record QueuedDamage(
            ComponentKey component, int amount, boolean overload, int loadWatts, int ratingWatts,
            int stress) {
    }

    private record ReactorJournalKey(
            ReactorMode mode, ThermalAlarmLevel level, ReactorAlarmCause cause) {
    }
}
