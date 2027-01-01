package dev.voidcraft.domain.power;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.survey.SurveyInstrumentTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.computer.ComputerCoreRatings;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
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
import java.util.function.ToIntFunction;

/**
 * Authoritative P5 allocation: generation, storage, consumers, priorities, and attached loads.
 *
 * <p>Reads {@link PowerNetworkSystem#published(ShipKey)} only — never the live graph. A missing
 * published view is treated as empty rather than skipped, so attached actuators cannot keep a
 * stale power fraction. Writes actuator power fractions onto thruster extensions so P6
 * feasibility sees this tick's watts. Same-tick transient reservations expire at the end of the
 * solve. Storage energy and non-default priorities persist dirty-only (energy at most once per
 * {@link #ENERGY_SAVE_TICKS}); derived flows do not.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerAllocationSystem implements ComponentListener, ShipLifecycleListener {

    /**
     * Rated draw of one operational standard actuator, in watts, matching a default consumer. A
     * light or capital actuator draws its class's rating instead (Issue #271) — see
     * {@link ThrusterTypes#demandWatts}, which returns exactly this for every standard actuator.
     */
    public static final int DEFAULT_ACTUATOR_DEMAND_WATTS = 8;

    /**
     * Ticks a ship's changed stored energy may wait before it is written. A charging or draining battery changes every
     * tick; without this every such ship would write a file 20 times a second. Priorities, unload and shutdown write
     * at once.
     */
    public static final int ENERGY_SAVE_TICKS = 100;

    private static final double FRACTION_EPSILON = 1.0e-6;

    private final ComponentRegistry components;
    private final PowerNetworkSystem topology;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, Map<PowerNodeId, Integer>> stored = new LinkedHashMap<>();
    private final Map<ShipKey, Map<PowerNodeId, PowerPriority>> priorities = new LinkedHashMap<>();
    private final Map<ShipKey, Map<PowerNodeId, Integer>> transients = new LinkedHashMap<>();
    private final Map<ShipKey, PowerAllocationView> last = new LinkedHashMap<>();
    /**
     * Ships whose last solve read no computed topology (her graph was re-admitted after a lifecycle fence, and P4 had
     * not yet published a view of it): it served nothing because nothing was known, not because nothing was powered.
     */
    private final Set<ShipKey> solvedBlind = new LinkedHashSet<>();
    /**
     * Each ship's {@link PowerAllocator.Index}, rebuilt only when its published topology changes: a
     * tick's solve then costs the ship's loads and sources, not the conduits between them (Issue #279).
     */
    private final Map<ShipKey, PowerAllocator.Index> indexes = new LinkedHashMap<>();
    private final Map<ShipKey, JournalKey> lastJournaled = new LinkedHashMap<>();
    private final Map<ShipKey, Long> journalSequences = new LinkedHashMap<>();
    private final LifeSupportLock lifeSupportLock = new LifeSupportLock();
    private ToIntFunction<ComponentGrade> lifeSupportRating =
            grade -> dev.voidcraft.model.atmosphere.LifeSupportMath.wattsFor(
                    dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults(), grade);
    private java.util.function.Function<ShipKey, dev.voidcraft.model.combat.ShipCombatStatus> combatStatus =
            ship -> dev.voidcraft.model.combat.ShipCombatStatus.OPERATIONAL;
    private java.util.function.Function<ShipKey, dev.voidcraft.model.bridge.AlertLevel> conditionLevel =
            ship -> dev.voidcraft.model.bridge.AlertLevel.NOMINAL;
    private final Set<ShipKey> persistDirty = new LinkedHashSet<>();
    /** The tick each ship's stored energy first changed since it was last written. */
    private final Map<ShipKey, Long> energyDirtySince = new LinkedHashMap<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    private final Map<ShipKey, PowerAllocationPersistState> pendingInstall = new LinkedHashMap<>();
    private Optional<GenerationGovernor> governor = Optional.empty();
    private PowerDistributionLookup distribution = PowerDistributionLookup.BALANCED;
    private TractorStandby tractorStandby = TractorStandby.ALWAYS;

    /**
     * Tractor v2: whether a cold tractor emitter with nothing reserved stands by on its 5% (it does unless the crew
     * switched it off, or it is tripped or browned out). Kept in the tractor system; read here as a port.
     */
    @FunctionalInterface
    public interface TractorStandby {
        /** Every emitter stands by: the default until the tractor system is wired. */
        TractorStandby ALWAYS = (ship, emitter) -> true;

        /**
         * @param ship the ship
         * @param emitter the emitter
         * @return whether it draws its standby share
         */
        boolean standsBy(ShipKey ship, ComponentKey emitter);
    }

    /** Off only in the differential test that proves the memo changes nothing. */
    private boolean memoize = true;
    /** How many times {@link #solve} ran the allocator's main solve, for that test. */
    private long solves;
    /** How many times {@link #solve} built a ship's loads from her records, for that test. */
    private long loadBuilds;
    /** Each ship's last main solve: its every input, and its answer. */
    private final Map<ShipKey, Solved> solvedMemo = new java.util.HashMap<>();
    /** Each ship's last loads, with everything they were built from. */
    private final Map<ShipKey, Loads> loadsMemo = new java.util.HashMap<>();
    /** Each ship's last actuator writes, and her registry's change stamp after them. */
    private final Map<ShipKey, Written> writtenMemo = new java.util.HashMap<>();

    /**
     * @param components the registry actuators and consumers live in
     * @param topology the P4 publisher this solver reads
     */
    public PowerAllocationSystem(ComponentRegistry components, PowerNetworkSystem topology) {
        this(components, topology, Optional.empty());
    }

    /**
     * @param components the registry actuators and consumers live in
     * @param topology the P4 publisher this solver reads
     * @param journal causal journal for material allocation transitions
     */
    public PowerAllocationSystem(
            ComponentRegistry components,
            PowerNetworkSystem topology,
            Optional<BoundedCausalJournal> journal) {
        this.components = Objects.requireNonNull(components, "components");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /**
     * Reads each ship's power distribution from her Helm (task #35, ADR-0098): above a balanced engine share her
     * actuators draw more, as they are rated for more thrust. A composition-root activity, before the first tick;
     * without it every ship is balanced.
     *
     * @param lookup where the distribution is kept
     */
    public void useDistribution(PowerDistributionLookup lookup) {
        this.distribution = Objects.requireNonNull(lookup, "lookup");
    }

    /**
     * Tractor v2: which cold emitters stand by on their 5% (see {@link TractorStandby}). A composition-root activity,
     * before the first tick.
     *
     * @param standby the tractor system's answer
     */
    public void useTractorStandby(TractorStandby standby) {
        this.tractorStandby = Objects.requireNonNull(standby, "standby");
    }

    /**
     * Installs the ADR-0017 generation governor whose ramped ceilings bound each solve.
     *
     * @param generationGovernor the reactor system, or {@code null} to run ungoverned
     */
    public void governGeneration(GenerationGovernor generationGovernor) {
        this.governor = Optional.ofNullable(generationGovernor);
    }

    /**
     * Allocates one admitted ship against its published view.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the allocation, empty when the ship has no published power view
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Optional<PowerAllocationView> solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.epoch().equals(ship.epoch())) {
            return Optional.empty();
        }
        Optional<PowerPublishedView> publishedView = topology.published(ship.ship());
        PowerPublishedView published = publishedView.orElseGet(() -> PowerPublishedView.empty(ship.ship(), 0L));
        Map<PowerNodeId, Integer> extra = transients.getOrDefault(ship.ship(), Map.of());
        Loads loads = loadsOf(ship.ship(), extra);
        ActuatorLoads actuators = loads.actuators();
        List<PowerAttachedLoad> baseLoads = loads.attached();
        List<PowerAttachedLoad> attached =
                topology.emergency().mode(ship.ship()) == dev.voidcraft.model.power.EmergencyPowerMode.COMBAT
                        ? combatPriorities(ship.ship(), baseLoads) : baseLoads;
        transients.remove(ship.ship());
        Map<PowerNodeId, Integer> previousStored =
                stored.getOrDefault(ship.ship(), Map.of());
        PowerAllocator.Index index = indexes.get(ship.ship());
        if (index == null || !index.isFor(published)) {
            index = PowerAllocator.index(published);
            indexes.put(ship.ship(), index);
        }
        Map<PowerNodeId, PowerPriority> ranks = priorities.getOrDefault(ship.ship(), Map.of());
        Map<PowerNodeId, Integer> ceilings = governor.map(g -> g.generationCeilings(ship.ship())).orElse(Map.of());
        PowerAllocationView view = allocate(ship.ship(), published, index, previousStored, ranks, extra, attached,
                ceilings);
        Set<dev.voidcraft.model.power.PowerNetworkId> lock = Set.of();
        if (view.solvable() && lifeSupportLock.hasBatteries(published)) {
            List<PowerAttachedLoad> lockLoads = withIdleLifeSupport(ship.ship(), attached);
            lock = lifeSupportLock.select(ship.ship(), tick.tick(), published, index, view, lockLoads,
                    combatStatus.apply(ship.ship()), conditionLevel.apply(ship.ship()),
                    () -> PowerAllocator.allocate(published, Map.of(), ranks, extra, attached, ceilings));
            if (!lock.isEmpty()) {
                view = PowerAllocator.allocate(published, index, previousStored, ranks, extra, attached, ceilings,
                        lock);
            }
            Set<dev.voidcraft.model.power.PowerNetworkId> held = lock;
            PowerAllocator.Index solved = index;
            lifeSupportLock.measure(ship.ship(), published, view, () -> PowerAllocator.allocate(published, solved,
                    previousStored, ranks, extra, atFullDraw(ship.ship(), lockLoads), ceilings, held));
        } else if (view.solvable()) {
            lifeSupportLock.forget(ship.ship());
        }
        topology.emergency().observe(ship, tick, published, view, previousStored, ranks, extra, attached, ceilings,
                lock);
        stored.put(ship.ship(), new LinkedHashMap<>(view.storedEnergy()));
        last.put(ship.ship(), view);
        if (publishedView.isPresent() && topology.computed(ship.ship())) {
            solvedBlind.remove(ship.ship());
        } else {
            solvedBlind.add(ship.ship());
        }
        if (!view.storedEnergy().equals(previousStored)) {
            energyDirtySince.putIfAbsent(ship.ship(), tick.tick());
        }
        Long since = energyDirtySince.get(ship.ship());
        if (since != null && tick.tick() - since >= ENERGY_SAVE_TICKS) {
            persistDirty.add(ship.ship());
        }
        writeActuatorFractions(ship.ship(), view, actuators.unpowerable(), tick);
        journalTransition(ship.ship(), view, tick);
        return Optional.of(view);
    }

    /**
     * The full draw of one working life support unit of each class, which the lock's clock is timed at. A
     * composition-root activity, given the atmosphere system's own tuning; without it the production tuning is used.
     *
     * @param rating watts by class
     */
    public void rateLifeSupport(ToIntFunction<ComponentGrade> rating) {
        lifeSupportRating = Objects.requireNonNull(rating, "rating");
    }

    /**
     * What the life support lock reads: the ship's committed combat status and her condition level. A composition-root
     * activity; without it every ship is OPERATIONAL and NOMINAL.
     *
     * @param status the authoritative combat status (ADR-0121)
     * @param level the committed condition level
     */
    public void attachLockInputs(
            java.util.function.Function<ShipKey, dev.voidcraft.model.combat.ShipCombatStatus> status,
            java.util.function.Function<ShipKey, dev.voidcraft.model.bridge.AlertLevel> level) {
        combatStatus = Objects.requireNonNull(status, "status");
        conditionLevel = Objects.requireNonNull(level, "level");
    }

    public LifeSupportLock.Status lifeSupportStatus(ShipKey ship) {
        return lifeSupportLock.status(ship);
    }

    /** Called by the admitted Engineering or Captain station command. */
    public boolean releaseLifeSupportLock(ShipHandle ship) {
        return ship.equals(liveHandles.get(ship.ship())) && lifeSupportLock.release(ship.ship());
    }

    /**
     * The most recent P5 result for a ship.
     *
     * @param ship the ship
     * @return empty when the ship has never been solved this process
     */
    public dev.voidcraft.model.power.EmergencyPowerStatus emergencyStatus(ShipKey ship) {
        return topology.emergency().status(ship);
    }

    public Optional<PowerAllocationView> last(ShipKey ship) {
        return Optional.ofNullable(last.get(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * Whether her last allocation says what her loads are served: a solve has run since her last lifecycle fence, and
     * it read her published topology. A move or a reload (leaving {@code ACTIVE}) forgets her allocation, and the graph
     * is re-admitted before it is published again; until then an unserved load is unknown, not unpowered (seen live
     * 2026-12-28: a warp move let go of everyone her artificial gravity held, for the tick it was not known).
     *
     * @param ship the ship
     * @return true when {@link #last} describes her loads
     */
    public boolean knows(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return last.containsKey(ship) && !solvedBlind.contains(ship);
    }

    /**
     * Why {@link #knows} is false for her, in words, for a log line (final review 2, finding 4).
     *
     * @param ship the ship
     * @return "known", or what is waited for: a solve, or P4 ({@link PowerNetworkSystem#topologyState})
     */
    public String unknownBecause(ShipKey ship) {
        if (knows(ship)) {
            return "known";
        }
        return topology.computed(ship) ? "her topology is computed, and no solve has read it yet"
                : "P4: " + topology.topologyState(ship);
    }

    /**
     * The network a load at a cell attaches to in the topology the most recent P5 solve used: the
     * network that would serve it (Issue #312 reads it to decide whether intact equipment can still be
     * powered). Read from the index that solve already built, so it costs a cell lookup.
     *
     * @param ship the ship
     * @param cell the load's ship-local cell
     * @return the network, empty when nothing conducting touches the cell or the ship was never solved
     */
    public Optional<PowerNetworkId> networkAt(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(cell, "cell");
        PowerAllocator.Index index = indexes.get(Objects.requireNonNull(ship, "ship"));
        return index == null ? Optional.empty() : Optional.ofNullable(index.attached(cell));
    }

    /**
     * Commands a consumer or actuator's shedding band.
     *
     * @param ship the incarnation
     * @param consumer the load
     * @param priority the commanded band
     * @return the band, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<PowerPriority> setPriority(
            ShipHandle ship, ComponentKey consumer, PowerPriority priority) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(priority, "priority");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.SHIP_UNKNOWN, ship));
        }
        if (!live.epoch().equals(ship.epoch())) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.EPOCH_SUPERSEDED, ship));
        }
        ComponentResult<ComponentRecord> lookup = components.get(consumer, ship.ship());
        if (!lookup.isAvailable()) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, ship, consumer));
        }
        if (!isLoad(lookup.orElseThrow())) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.NOT_A_CONSUMER, ship, consumer));
        }
        PowerNodeId node = PowerNodeId.ofComponent(consumer);
        if (priority == defaultPriority(lookup.orElseThrow())) {
            Map<PowerNodeId, PowerPriority> ranks = priorities.get(ship.ship());
            if (ranks != null) {
                ranks.remove(node);
                if (ranks.isEmpty()) {
                    priorities.remove(ship.ship());
                }
            }
        } else {
            priorities.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>())
                    .put(node, priority);
        }
        persistDirty.add(ship.ship());
        return PowerResult.of(priority);
    }

    /**
     * Adds same-tick extra demand to a consumer or actuator. Expires at the next {@link #solve}.
     *
     * @param ship the incarnation
     * @param consumer the load
     * @param extraWatts non-negative additional demand
     * @return the extra watts, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<Integer> reserveTransient(
            ShipHandle ship, ComponentKey consumer, int extraWatts) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(consumer, "consumer");
        if (extraWatts < 0) {
            throw new IllegalArgumentException(
                    "transient demand must not be negative, got " + extraWatts);
        }
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.SHIP_UNKNOWN, ship));
        }
        if (!live.epoch().equals(ship.epoch())) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.EPOCH_SUPERSEDED, ship));
        }
        ComponentResult<ComponentRecord> lookup = components.get(consumer, ship.ship());
        if (!lookup.isAvailable()) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, ship, consumer));
        }
        if (!isLoad(lookup.orElseThrow())) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.NOT_A_CONSUMER, ship, consumer));
        }
        transients.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>())
                .merge(PowerNodeId.ofComponent(consumer), extraWatts, Math::addExact);
        return PowerResult.of(extraWatts);
    }

    /**
     * Stages durable allocation state for adoption when the ship is admitted.
     *
     * @param state the persisted snapshot
     */
    public void install(PowerAllocationPersistState state) {
        Objects.requireNonNull(state, "state");
        pendingInstall.put(state.ship(), state);
        retiredShips.remove(state.ship());
        if (liveHandles.containsKey(state.ship())) {
            adopt(state);
        }
    }

    /**
     * Drops staged and live allocation state for a ship.
     *
     * @param ship the ship
     */
    public void uninstall(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        pendingInstall.remove(ship);
        drop(ship);
    }

    /**
     * Dirty allocation snapshots waiting to be written.
     *
     * @return per-ship durable state
     */
    public List<PowerAllocationPersistState> snapshotDirty() {
        List<PowerAllocationPersistState> snapshots = new ArrayList<>();
        for (ShipKey ship : persistDirty) {
            snapshots.add(new PowerAllocationPersistState(
                    ship,
                    stored.getOrDefault(ship, Map.of()),
                    priorities.getOrDefault(ship, Map.of())));
        }
        return List.copyOf(snapshots);
    }

    /**
     * Clears dirty flags for snapshots that were written.
     *
     * @param written the captures that landed
     */
    public void acknowledge(List<PowerAllocationPersistState> written) {
        Objects.requireNonNull(written, "written");
        for (PowerAllocationPersistState state : written) {
            persistDirty.remove(state.ship());
            energyDirtySince.remove(state.ship());
        }
    }

    /** Marks every ship with unwritten stored energy dirty now, for shutdown. */
    public void flushAll() {
        persistDirty.addAll(energyDirtySince.keySet());
    }

    /** Ships whose allocation files should be deleted. */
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
        if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            migrate(
                    transferred.before().ship(),
                    transferred.after().ship(),
                    PowerNodeId.ofComponent(transferred.after().key()));
        } else if (event instanceof ComponentEvent.Removed removed) {
            PowerNodeId node = PowerNodeId.ofComponent(removed.record().key());
            ShipKey ship = removed.record().ship();
            Map<PowerNodeId, Integer> energy = stored.get(ship);
            if (energy != null) {
                energy.remove(node);
            }
            Map<PowerNodeId, PowerPriority> ranks = priorities.get(ship);
            if (ranks != null) {
                ranks.remove(node);
            }
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        if (transition.to() == ShipLifecycleState.ACTIVE
                || transition.to() == ShipLifecycleState.DISCOVERED) {
            PowerAllocationPersistState pending = pendingInstall.remove(key);
            if (pending != null) {
                adopt(pending);
            }
        }
        if (transition.runsLifecycleFence()) {
            last.remove(key);
            solvedBlind.remove(key);
            transients.remove(key);
            if (energyDirtySince.containsKey(key)) {
                persistDirty.add(key);
            }
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            drop(key);
            liveHandles.remove(key);
            retiredShips.add(key);
        }
    }

    /**
     * Splits this ship's actuators into the ones that can draw watts this tick and the ones that
     * cannot, in one pass over the capability index.
     *
     * <p>Both halves matter to P6. The drawing half becomes attached demand; the other half must
     * still have its power fraction driven to zero, because a fraction nobody rewrites is a
     * fraction the feasibility reducer keeps believing — see {@link #writeActuatorFractions}.
     */
    private ActuatorLoads actuatorLoads(ShipKey ship) {
        List<ComponentRecord> drawing = new ArrayList<>();
        List<ComponentRecord> unpowerable = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                unpowerable.add(record);
            } else {
                drawing.add(record);
            }
        }
        return new ActuatorLoads(drawing, unpowerable);
    }

    /** Combat policy raises tactical sensing and defensive loads, never life support or a manual rank. */
    private List<PowerAttachedLoad> combatPriorities(ShipKey ship, List<PowerAttachedLoad> loads) {
        Map<PowerNodeId, PowerPriority> ranks = priorities.getOrDefault(ship, Map.of());
        List<PowerAttachedLoad> result = new ArrayList<>(loads.size());
        for (PowerAttachedLoad load : loads) {
            var record = components.get(load.key(), ship);
            boolean raise = false;
            if (record.isAvailable() && !ranks.containsKey(PowerNodeId.ofComponent(load.key()))
                    && load.priority() == PowerPriority.NORMAL) {
                var type = record.orElseThrow().typeId();
                raise = type.equals(ShieldEmitterTypes.EMITTER) || SensorTypes.tuningOf(type).isPresent()
                        || dev.voidcraft.domain.hullfield.HullFieldTypes.isEmitter(type)
                        || EwarTypes.tuningOf(type).isPresent();
            }
            result.add(raise ? new PowerAttachedLoad(load.key(), load.cell(), load.demandWatts(), PowerPriority.HIGH,
                    load.lifeSupport()) : load);
        }
        return result;
    }

    private List<PowerAttachedLoad> attachedLoads(ShipKey ship, ActuatorLoads actuators,
            List<StandbyAnswer> asked) {
        List<PowerAttachedLoad> loads = new ArrayList<>();
        Map<PowerNodeId, PowerPriority> ranks = priorities.getOrDefault(ship, Map.of());
        Map<PowerNodeId, Integer> extra = transients.getOrDefault(ship, Map.of());
        // ADR-0098: engines given more than a balanced share are rated for more thrust and draw for it; given less,
        // every actuator but a lift engine is rated for less and draws less (ThrusterTypes.enginePipScale).
        double factor = distribution.distributionOf(ship).factor(PowerFamily.ENGINES);
        for (ComponentRecord record : actuators.drawing()) {
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int rated = ThrusterTypes.demandWatts(record);
            double scale = ThrusterTypes.enginePipScale(record.typeId(), factor);
            int demand = (scale == 1.0 ? rated : (int) Math.round(rated * scale)) + extra.getOrDefault(node, 0);
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.HIGH)));
        }
        // Shield emitters draw only what Issue #21 reserved this tick (ADR-0016 D7); an idle
        // emitter is not a load and does not churn generation. The per-record zero-demand checks
        // below preserve that rule while allowing continuous attached loads such as sensors and
        // hull cameras to run on ticks with no transient command demand.
        for (ComponentRecord record : reserving(ship, ShieldEmitterTypes.SHIELD_EMITTER, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        // Weapon mounts draw only what Issue #25 reserved this tick while charging, the same
        // same-tick-transient idiom shield emitters use (ADR-0016 D7): an idle or fully-charged
        // weapon is not a load and does not churn generation.
        for (ComponentRecord record : reserving(ship, WeaponTypes.WEAPON_MOUNT, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.HIGH)));
        }
        // Life-support units, same idiom again, on CRITICAL. ADR-0034 D3 makes the watts the whole
        // gate: a unit whose conduit was cut is served nothing here and therefore moves no gas at
        // all, which is why the demand is reserved against the unit's own component and joined to a
        // network by its placement rather than declared by the atmosphere system.
        for (ComponentRecord record
                : reserving(ship, AtmosphereTypes.LIFE_SUPPORT_UNIT, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.CRITICAL), true));
        }
        // Airlock pumps, same idiom, also CRITICAL. A parked lock draws nothing; Issue #129
        // reserves watts only while a cycle is actually moving gas, and a pump that is served less
        // than it asked for stalls its cycle in a reported state rather than finishing anyway.
        for (ComponentRecord record
                : reserving(ship, AtmosphereTypes.AIRLOCK_CONTROL, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.CRITICAL)));
        }
        // Door motors are transient CRITICAL loads. An idle door draws nothing; Issue #30 reserves
        // watts only while a manual movement or automatic bulkhead retry is pending.
        for (ComponentRecord record
                : reserving(ship, AtmosphereTypes.DOOR_CONTROLLABLE, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.CRITICAL)));
        }
        // Point-defense mounts draw only what Issue #26 reserved this tick for a non-OFF mode, the
        // same-tick transient idiom weapon mounts and shield emitters use: an OFF mount is not
        // a load and does not churn generation. Recognizing PointDefenseTypes.MOUNT here (and in
        // isLoad/defaultPriority below) is Issue #26's own addition: without it,
        // PointDefenseSystem.engage's per-engagement power check could never observe a nonzero
        // delivered share in practice, and every mount would be permanently power-starved
        // regardless of how much generation the ship has.
        for (ComponentRecord record : reserving(ship, PointDefenseTypes.CAPABILITY, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.HIGH)));
        }
        // Launcher mounts draw only what Issue #26 reserved this tick, the same-tick transient
        // idiom weapon mounts, shield emitters, and point-defense mounts use: a launcher with no
        // reserved demand this tick is not a load and does not churn generation.
        for (ComponentRecord record
                : reserving(ship, LauncherTypes.LAUNCHER_CAPABILITY, extra)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.HIGH)));
        }
        // Sensor arrays draw continuously rather than in the same-tick transient idiom the mounts
        // above use, because an array is not a thing a crew fires — it is a thing that is either
        // running or not. Issue #35's suite maths treats an unpowered array as silent, so this is
        // the load that makes "the reactor browned out and we went blind" a real outcome rather
        // than a described one.
        for (ComponentRecord record : components.byCapability(ship, SensorTypes.SENSOR_ARRAY)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            Optional<SensorArrayTuning> tuning = SensorTypes.tuningOf(record);
            if (tuning.isEmpty() || tuning.get().powerDrawWatts() == 0) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    tuning.get().powerDrawWatts() + extra.getOrDefault(node, 0),
                    ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        // ADR-0186: a warp scanner listens all the time, so it draws continuously as an array does, its class's draw,
        // and a brown-out blinds it.
        for (ComponentRecord record
                : components.byCapability(ship, dev.voidcraft.domain.sensor.WarpScannerTypes.CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    dev.voidcraft.model.warp.WarpScannerClasses.drawWatts(record.grade())
                            + extra.getOrDefault(node, 0),
                    ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        // A survey instrument (plan 8.4) is a continuous load like an array: running or not.
        for (ComponentRecord record
                : components.byCapability(ship, SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            int rated = SurveyInstrumentTypes.rowOf(record).map(row -> row.tuning().powerDrawWatts()).orElse(0);
            if (rated == 0) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            loads.add(new PowerAttachedLoad(record.key(), record.placement().cell(),
                    rated + extra.getOrDefault(node, 0), ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        // A hull camera is a continuous presentation instrument like a sensor array: it must be
        // served on the authority that selected it, not inferred from what this client can see.
        // Keeping it an attached load means the camera shares topology with the installed power
        // components without pretending that it is an extra power block at the same cell.
        for (ComponentRecord record
                : components.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            int demand = HullCameraTypes.tuningOf(record.typeId())
                    .map(tuning -> tuning.powerDrawWatts() + extra.getOrDefault(
                            PowerNodeId.ofComponent(record.key()), 0))
                    .orElse(0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(PowerNodeId.ofComponent(record.key()), PowerPriority.NORMAL)));
        }
        // Tractor emitters draw what ADR-0072 reserved this tick for a beam or (tractor v2) a phase of the cycle, the
        // same-tick transient idiom weapon mounts use. Tractor v2: a cold emitter with nothing reserved stands by on
        // 5% of its draw (TractorTuning.COLD_DRAW_PERMILLE), a continuous load like a sensor's, unless its crew
        // switched it off or it is tripped or browned out (tractorStandby). A reservation already holds the standby
        // share, so it replaces it. NORMAL by default, with shields and sensors and below the guns and thrusters;
        // Engineering can raise it with power.set_priority, since isLoad knows the type.
        for (ComponentRecord record : components.byCapability(ship, TractorTypes.TRACTOR_EMITTER)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            int demand = extra.getOrDefault(node, 0);
            if (demand <= 0) {
                int strength = record.extension()
                        .filter(dev.voidcraft.model.tractor.TractorEmitterExtension.class::isInstance)
                        .map(extension -> ((dev.voidcraft.model.tractor.TractorEmitterExtension) extension)
                                .strengthPermille())
                        .orElse(dev.voidcraft.model.tractor.TractorEmitterExtension.MAX_STRENGTH_PERMILLE);
                boolean standing = tractorStandby.standsBy(ship, record.key());
                asked.add(new StandbyAnswer(record.key(), standing));
                demand = standing
                        ? TractorTypes.tuningOf(record).map(tuning -> tuning.phaseDrawWatts(
                                dev.voidcraft.model.tractor.TractorEmitterPhase.COLD, strength)).orElse(0)
                        : 0;
            }
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        // ADR-0148: hull field emitters and cloaking devices draw only what HullFieldSystem reserved this tick, the
        // same-tick transient idiom shield and tractor emitters use: an idle emitter or a device with no field up is
        // not a load. Emitters shed with the shields they back (NORMAL); a cloaking device sheds with the guns
        // (HIGH), because a field that browns out drops the ship's cover all at once.
        for (ComponentRecord record : reserving(ship, dev.voidcraft.domain.hullfield.HullFieldTypes.HULL_FIELD,
                extra)) {
            addReserved(loads, ranks, extra, record, PowerPriority.NORMAL);
        }
        for (ComponentRecord record : reserving(ship, dev.voidcraft.domain.hullfield.CloakingDeviceTypes.CLOAKING,
                extra)) {
            addReserved(loads, ranks, extra, record, PowerPriority.HIGH);
        }
        // ADR-0152: a transporter core and its pattern buffers draw only what TransporterSystem reserved this tick, and
        // shed with the ship's ordinary systems (NORMAL): an idle core and buffer are small loads, and a charge is the
        // crew's choice to spend power.
        for (ComponentRecord record : reserving(ship,
                dev.voidcraft.domain.transporter.TransporterTypes.POWERED, extra)) {
            addReserved(loads, ranks, extra, record, PowerPriority.NORMAL);
        }
        // ADR-0149: a phaser armory rack draws only what ArmoryChargingSystem reserved for what it is charging this
        // tick, and sheds first (LOW): recharging spare sidearms is the last thing a ship in trouble powers.
        for (ComponentRecord record : reserving(ship,
                dev.voidcraft.domain.weapon.personal.ArmoryRackTypes.RACK_CAPABILITY, extra)) {
            addReserved(loads, ranks, extra, record, PowerPriority.LOW);
        }
        // ADR-0171: a warp coil draws only what the warp drive reserved this tick, charging the field or sustaining
        // the bubble, and sheds with the ship's ordinary systems (NORMAL): charging is the crew's choice to spend
        // power, and Engineering can raise the coils with power.set_priority when a starved bubble would drop her
        // out of warp.
        for (ComponentRecord record : reserving(ship, dev.voidcraft.domain.warp.WarpCoilTypes.COIL_CAPABILITY,
                extra)) {
            addReserved(loads, ranks, extra, record, PowerPriority.NORMAL);
        }
        // ADR-0185: a Transwarp or Riptide core draws only what the warp drive reserved for the attempt in hand, and
        // sheds with the coils it serves (NORMAL).
        for (var capability : List.of(dev.voidcraft.domain.warp.WarpDriveCoreTypes.TRANSWARP_CAPABILITY,
                dev.voidcraft.domain.warp.WarpDriveCoreTypes.RIPTIDE_CAPABILITY)) {
            for (ComponentRecord record : reserving(ship, capability, extra)) {
                addReserved(loads, ranks, extra, record, PowerPriority.NORMAL);
            }
        }
        // A gravity generator is a continuous load for the same reason (ADR-0079): its field is on
        // only while it is served, so a brown-out that drops it is a crew that loses the deck.
        for (ComponentRecord record
                : components.byCapability(ship, GravityGeneratorTypes.GENERATOR_CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            int demand = GravityGeneratorTypes.tuningOf(record)
                    .map(tuning -> tuning.powerDrawWatts() + extra.getOrDefault(
                            PowerNodeId.ofComponent(record.key()), 0))
                    .orElse(0);
            if (demand == 0) {
                continue;
            }
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    demand,
                    ranks.getOrDefault(PowerNodeId.ofComponent(record.key()), PowerPriority.NORMAL)));
        }
        // A computer core is a continuous load for the same reason (ADR-0136): the ship's computer runs only
        // while a core is served, so a brown-out that drops every core is a crew whose computer goes silent.
        for (ComponentRecord record : components.byCapability(ship, ComputerCoreTypes.CORE_CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED
                    || !ComputerCoreTypes.isCore(record)) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    ComputerCoreRatings.POWER_DRAW_WATTS + extra.getOrDefault(node, 0),
                    ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        // Electronic-warfare emitters draw continuously for the same reason arrays do, and read
        // the same way: EwarMath treats an emitter served fewer watts than its tuning asks for as
        // silent, so without this branch every emitter on a live server would radiate nothing and
        // the whole subsystem would be a described feature rather than a simulated one. Only the
        // two capabilities, and only for emitters actually commanded to emit — an emitter in
        // STANDBY is not trying to do anything and should not compete for watts.
        for (ComponentRecord record : emitters(ship)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            // In the emitter's class (Issue #271): a capital emitter draws three times the watts.
            Optional<EwarEmitterTuning> tuning = EwarTypes.tuningOf(record);
            if (tuning.isEmpty() || tuning.get().powerDrawWatts() == 0 || !commandedToEmit(record)
                    || healthPermille(record.health()) < tuning.get().minimumHealthPermille()) {
                // The health floor is checked here as well as in EwarSystem's own published
                // demand, so the two agree about which emitters are loads. Heat is the one term
                // they cannot agree on: it lives in the emitter runtime rather than on the
                // component, and this allocator has no route to it. The consequence is bounded and
                // worth stating — an emitter that saturates still draws its watts for the tick it
                // trips on, and asks for nothing from the next one.
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(record.key());
            loads.add(new PowerAttachedLoad(
                    record.key(),
                    record.placement().cell(),
                    tuning.get().powerDrawWatts() + extra.getOrDefault(node, 0),
                    ranks.getOrDefault(node, PowerPriority.NORMAL)));
        }
        return loads;
    }

    /**
     * The attached loads plus every working life support unit drawing nothing this tick, at 0 W, so the lock sees
     * which networks carry air even while the rooms are full. For the lock only; the solve never sees these.
     */
    /** The lock's loads with every working life support unit asking at least its full draw. For the clock only. */
    private List<PowerAttachedLoad> atFullDraw(ShipKey ship, List<PowerAttachedLoad> lockLoads) {
        List<PowerAttachedLoad> loads = new ArrayList<>(lockLoads.size());
        for (PowerAttachedLoad load : lockLoads) {
            int full = load.lifeSupport() ? components.get(load.key(), ship).value()
                    .map(record -> lifeSupportRating.applyAsInt(record.grade())).orElse(0) : 0;
            loads.add(full > load.demandWatts() ? new PowerAttachedLoad(load.key(), load.cell(), full,
                    load.priority(), true) : load);
        }
        return loads;
    }

    private List<PowerAttachedLoad> withIdleLifeSupport(ShipKey ship, List<PowerAttachedLoad> attached) {
        Set<ComponentKey> drawing = new java.util.HashSet<>();
        for (PowerAttachedLoad load : attached) {
            if (load.lifeSupport()) {
                drawing.add(load.key());
            }
        }
        List<PowerAttachedLoad> loads = new ArrayList<>(attached);
        for (ComponentRecord record : components.byCapability(ship, AtmosphereTypes.LIFE_SUPPORT_UNIT)) {
            if (!drawing.contains(record.key())
                    && record.operatingState() != ComponentOperatingState.INOPERATIVE
                    && record.operatingState() != ComponentOperatingState.DESTROYED) {
                loads.add(new PowerAttachedLoad(record.key(), record.placement().cell(), 0, PowerPriority.CRITICAL,
                        true));
            }
        }
        return loads;
    }

    /**
     * The components of one capability that reserved watts this tick, in key order, found from the
     * tick's reservations rather than by walking every holder of the capability (Issue #279: a capital
     * hull's 2,749 doors, and hundreds of mounts, walked every tick for the handful that asked).
     * Allocation is ordered by priority and key, so the order they are listed in decides nothing.
     */
    private List<ComponentRecord> reserving(
            ShipKey ship, CapabilityId capability, Map<PowerNodeId, Integer> extra) {
        if (extra.isEmpty()) {
            return List.of();
        }
        List<ComponentRecord> found = new ArrayList<>();
        for (Map.Entry<PowerNodeId, Integer> reservation : extra.entrySet()) {
            if (reservation.getValue() <= 0) {
                continue;
            }
            ComponentKey key = new ComponentKey(reservation.getKey().value());
            if (!components.hasCapability(ship, key, capability)) {
                continue;
            }
            ComponentResult<ComponentRecord> record = components.get(key, ship);
            if (record.isAvailable()) {
                found.add(record.orElseThrow());
            }
        }
        found.sort(Comparator.comparingLong(record -> record.key().value()));
        return found;
    }

    /**
     * Every electronic-warfare emitter on a hull, keyed so a type declaring both capabilities is
     * counted once rather than twice.
     */
    private List<ComponentRecord> emitters(ShipKey ship) {
        Map<ComponentKey, ComponentRecord> found = new LinkedHashMap<>();
        for (ComponentRecord record : components.byCapability(ship, EwarTypes.EWAR_EMITTER)) {
            found.put(record.key(), record);
        }
        for (ComponentRecord record : components.byCapability(ship, EwarTypes.EWAR_DECOY)) {
            found.put(record.key(), record);
        }
        return List.copyOf(found.values());
    }

    /** The same health-to-permille reduction every other consumer of a component applies. */
    private static int healthPermille(ComponentHealth health) {
        if (health.maximum() <= 0) {
            return 0;
        }
        long permille = (long) health.current() * 1000L / health.maximum();
        return (int) Math.max(0L, Math.min(1000L, permille));
    }

    /** Whether an emitter's commanded mode is actually asking it to radiate. */
    private static boolean commandedToEmit(ComponentRecord record) {
        return record.extension()
                .filter(EwarExtension.class::isInstance)
                .map(EwarExtension.class::cast)
                .map(extension -> extension.mode().emitting())
                .orElse(false);
    }

    /**
     * Writes this tick's served fraction onto every actuator extension on the ship.
     *
     * <p>Every actuator, not only the ones that drew. An actuator that was not a load this tick
     * drew no watts, and an earlier revision simply left its last served fraction in place, so a
     * destroyed thruster went on reporting {@code power=1.00} to every inspector and persisted that
     * number through {@code ThrusterExtensionCodec} across a restart. Two reviewers checked whether
     * the stale value could also reach a wrench and found it could not: {@code ActuatorFeasibility}
     * excludes a destroyed or inoperative actuator before it looks at power, and a repaired one is
     * a load again at the next P5, which runs before P6. So this is the field's invariant rather
     * than a thrust bug — P5 owns {@code powerFraction} for every actuator on a solved ship, every
     * tick — and it is the same argument {@code PropulsionSystem.commitDemands} already makes for
     * an excluded actuator's committed throttle, which it writes for exactly the same reason.
     *
     * @param ship the ship
     * @param view this tick's allocation
     * @param unpowerable actuators that could not draw at all this tick
     * @param tick the writing tick
     */
    private void writeActuatorFractions(
            ShipKey ship,
            PowerAllocationView view,
            List<ComponentRecord> unpowerable,
            TickStamp tick) {
        // After a pass every actuator it names holds its fraction to within FRACTION_EPSILON, or has no thruster
        // record. If the next pass names the same fractions (the same view) and the same unpowerable actuators, and
        // no record of the ship was written since (her change stamp), every write of it would be skipped: so skip it.
        List<ComponentKey> unpowered = new ArrayList<>(unpowerable.size());
        unpowerable.forEach(record -> unpowered.add(record.key()));
        Written last = memoize ? writtenMemo.get(ship) : null;
        if (last != null && last.view() == view && last.unpowerable().equals(unpowered)
                && last.stamp() == components.changeStamp(ship)) {
            return;
        }
        for (Map.Entry<ComponentKey, PowerConsumerShare> entry : view.attached().entrySet()) {
            writeActuatorFraction(ship, entry.getKey(), entry.getValue().fraction(), tick);
        }
        for (ComponentRecord record : unpowerable) {
            writeActuatorFraction(ship, record.key(), 0.0, tick);
        }
        if (memoize) {
            writtenMemo.put(ship, new Written(view, unpowered, components.changeStamp(ship)));
        }
    }

    private void writeActuatorFraction(
            ShipKey ship, ComponentKey actuator, double next, TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(actuator, ship);
        if (!found.isAvailable()) {
            return;
        }
        ComponentRecord record = found.orElseThrow();
        if (record.extension().isEmpty()
                || !(record.extension().get() instanceof ThrusterExtension extension)) {
            return;
        }
        if (Math.abs(extension.powerFraction() - next) < FRACTION_EPSILON) {
            return;
        }
        components.update(
                record.key(),
                ship,
                record.revision(),
                record.health(),
                record.operatingState(),
                Optional.of(extension.withPowerFraction(next)),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
    }

    private void journalTransition(ShipKey ship, PowerAllocationView view, TickStamp tick) {
        if (journal.isEmpty()) {
            return;
        }
        int generation = 0;
        int consumption = 0;
        for (PowerNetworkFlow flow : view.flows().values()) {
            generation = Math.addExact(generation, flow.generation());
            consumption = Math.addExact(consumption, flow.consumption());
        }
        int shed = 0;
        for (PowerConsumerShare share : view.consumers().values()) {
            if (share.reason() != PowerShedReason.NONE) {
                shed++;
            }
        }
        for (PowerConsumerShare share : view.attached().values()) {
            if (share.reason() != PowerShedReason.NONE) {
                shed++;
            }
        }
        JournalKey now = new JournalKey(
                view.degrade(), shed, view.isolatedDemand(), view.solvable());
        if (now.equals(lastJournaled.get(ship))) {
            return;
        }
        lastJournaled.put(ship, now);
        long sequence = journalSequences.merge(ship, 1L, Long::sum);
        CausalSeverity severity = view.degrade() != PowerDegradeReason.NONE
                || view.isolatedDemand() > 0
                || shed > 0
                ? CausalSeverity.WARNING
                : CausalSeverity.INFO;
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.POWER_ALLOCATION,
                "power:allocate",
                InvalidationTopic.POWER_ALLOCATION,
                Optional.empty(),
                Optional.empty(),
                view.topologyVersion(),
                view.topologyVersion(),
                new CausalOutcome.PowerAllocation(
                        generation,
                        consumption,
                        shed,
                        view.isolatedDemand(),
                        !view.solvable(),
                        sequence),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                severity));
    }

    void memoize(boolean on) {
        memoize = on;
        solvedMemo.clear();
        loadsMemo.clear();
        writtenMemo.clear();
    }

    /**
     * The ship's actuator split and attached loads, or the ones built last tick when nothing they are built from has
     * changed. {@link #actuatorLoads} and {@link #attachedLoads} read her component records (every write of which
     * moves her registry's change stamp), this tick's reservations, her manual priorities, the Helm's engine share
     * and, for each cold tractor emitter with nothing reserved, the tractor system's standby answer
     * ({@link TractorStandby}), which no record holds: the crew's switch, a trip or a brownout changes it with no
     * write. The type rules they apply are functions of a record. So the same stamp, the same three inputs and the
     * same standby answers give equal loads, in the same order. Which emitters are asked is itself a function of the
     * records and reservations, so the same emitters are asked again, in the order they were; a ship with no emitter
     * asks nothing and pays nothing for it.
     */
    private Loads loadsOf(ShipKey ship, Map<PowerNodeId, Integer> extra) {
        long stamp = components.changeStamp(ship);
        Map<PowerNodeId, PowerPriority> ranks = priorities.getOrDefault(ship, Map.of());
        double engines = distribution.distributionOf(ship).factor(PowerFamily.ENGINES);
        Loads last = memoize ? loadsMemo.get(ship) : null;
        if (last != null && last.stamp() == stamp && Double.compare(last.engines(), engines) == 0
                && same(last.extra(), extra) && same(last.ranks(), ranks) && standingAsBefore(ship, last.standby())) {
            return last;
        }
        loadBuilds++;
        ActuatorLoads actuators = actuatorLoads(ship);
        List<StandbyAnswer> asked = new ArrayList<>();
        List<PowerAttachedLoad> attached = List.copyOf(attachedLoads(ship, actuators, asked));
        Loads built = new Loads(stamp, frozen(extra), frozen(ranks), engines, List.copyOf(asked),
                new ActuatorLoads(List.copyOf(actuators.drawing()), List.copyOf(actuators.unpowerable())),
                attached);
        if (memoize) {
            loadsMemo.put(ship, built);
        }
        return built;
    }

    private boolean standingAsBefore(ShipKey ship, List<StandbyAnswer> answers) {
        for (StandbyAnswer answer : answers) {
            if (tractorStandby.standsBy(ship, answer.emitter()) != answer.standing()) {
                return false;
            }
        }
        return true;
    }

    private record Loads(long stamp, List<Map.Entry<PowerNodeId, Integer>> extra,
            List<Map.Entry<PowerNodeId, PowerPriority>> ranks, double engines, List<StandbyAnswer> standby,
            ActuatorLoads actuators, List<PowerAttachedLoad> attached) {
    }

    /** What {@link TractorStandby} answered for one emitter when the loads were built. */
    private record StandbyAnswer(ComponentKey emitter, boolean standing) {
    }

    /**
     * {@link PowerAllocator#allocate}, or its answer last tick when every input is what it was. The allocator is a
     * function of these inputs alone (a static method; its index is derived from the view, which is an immutable
     * snapshot), so the same inputs give an equal view. The view and index are compared by identity, the maps entry
     * by entry in their order and the loads in theirs, so even what the allocator iterates is the same.
     */
    private PowerAllocationView allocate(ShipKey ship, PowerPublishedView published, PowerAllocator.Index index,
            Map<PowerNodeId, Integer> stored, Map<PowerNodeId, PowerPriority> ranks, Map<PowerNodeId, Integer> extra,
            List<PowerAttachedLoad> attached, Map<PowerNodeId, Integer> ceilings) {
        Solved last = memoize ? solvedMemo.get(ship) : null;
        if (last != null && last.published() == published && last.index() == index && same(last.stored(), stored)
                && same(last.ranks(), ranks) && same(last.extra(), extra) && same(last.ceilings(), ceilings)
                && last.attached().equals(attached)) {
            return last.view();
        }
        solves++;
        PowerAllocationView view = PowerAllocator.allocate(published, index, stored, ranks, extra, attached, ceilings);
        if (memoize) {
            solvedMemo.put(ship, new Solved(published, index, frozen(stored), frozen(ranks), frozen(extra),
                    List.copyOf(attached), frozen(ceilings), view));
        }
        return view;
    }

    private static <K, V> List<Map.Entry<K, V>> frozen(Map<K, V> map) {
        List<Map.Entry<K, V>> entries = new ArrayList<>(map.size());
        map.forEach((key, value) -> entries.add(Map.entry(key, value)));
        return entries;
    }

    private static <K, V> boolean same(List<Map.Entry<K, V>> frozen, Map<K, V> map) {
        if (frozen.size() != map.size()) {
            return false;
        }
        java.util.Iterator<Map.Entry<K, V>> was = frozen.iterator();
        for (Map.Entry<K, V> now : map.entrySet()) {
            Map.Entry<K, V> then = was.next();
            if (!then.getKey().equals(now.getKey()) || !then.getValue().equals(now.getValue())) {
                return false;
            }
        }
        return true;
    }

    private record Solved(PowerPublishedView published, PowerAllocator.Index index,
            List<Map.Entry<PowerNodeId, Integer>> stored, List<Map.Entry<PowerNodeId, PowerPriority>> ranks,
            List<Map.Entry<PowerNodeId, Integer>> extra, List<PowerAttachedLoad> attached,
            List<Map.Entry<PowerNodeId, Integer>> ceilings, PowerAllocationView view) {
    }

    private record Written(PowerAllocationView view, List<ComponentKey> unpowerable, long stamp) {
    }

    long solves() {
        return solves;
    }

    long loadBuilds() {
        return loadBuilds;
    }

    private void adopt(PowerAllocationPersistState state) {
        stored.put(state.ship(), new LinkedHashMap<>(state.storedEnergy()));
        priorities.put(state.ship(), new LinkedHashMap<>(state.priorities()));
    }

    private void drop(ShipKey ship) {
        solvedMemo.remove(ship);
        loadsMemo.remove(ship);
        writtenMemo.remove(ship);
        indexes.remove(ship);
        stored.remove(ship);
        priorities.remove(ship);
        transients.remove(ship);
        last.remove(ship);
        solvedBlind.remove(ship);
        lastJournaled.remove(ship);
        persistDirty.remove(ship);
        energyDirtySince.remove(ship);
        lifeSupportLock.forget(ship);
        pendingInstall.remove(ship);
        journalSequences.remove(ship);
    }

    private void migrate(ShipKey source, ShipKey target, PowerNodeId node) {
        move(stored, source, target, node);
        move(priorities, source, target, node);
        move(transients, source, target, node);
        persistDirty.add(source);
        persistDirty.add(target);
    }

    private static <V> void move(
            Map<ShipKey, Map<PowerNodeId, V>> byShip, ShipKey source, ShipKey target, PowerNodeId node) {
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

    private static void addReserved(List<PowerAttachedLoad> loads, Map<PowerNodeId, PowerPriority> ranks,
            Map<PowerNodeId, Integer> extra, ComponentRecord record, PowerPriority fallback) {
        if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                || record.operatingState() == ComponentOperatingState.DESTROYED) {
            return;
        }
        PowerNodeId node = PowerNodeId.ofComponent(record.key());
        int demand = extra.getOrDefault(node, 0);
        if (demand == 0) {
            return;
        }
        loads.add(new PowerAttachedLoad(record.key(), record.placement().cell(), demand,
                ranks.getOrDefault(node, fallback)));
    }

    private static boolean isLoad(ComponentRecord record) {
        return record.typeId().equals(PowerTypes.CONSUMER)
                || ThrusterTypes.isActuatorType(record.typeId())
                || record.typeId().equals(ShieldEmitterTypes.EMITTER)
                || WeaponTypes.isMountType(record.typeId())
                || record.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)
                || record.typeId().equals(AtmosphereTypes.DOOR)
                || record.typeId().equals(AtmosphereTypes.AIRLOCK_CONTROLLER)
                || record.typeId().equals(PointDefenseTypes.MOUNT)
                || record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)
                || SensorTypes.tuningOf(record.typeId()).isPresent()
                || SurveyInstrumentTypes.isInstrument(record.typeId())
                || HullCameraTypes.tuningOf(record.typeId()).isPresent()
                || GravityGeneratorTypes.tuningOf(record).isPresent()
                || ComputerCoreTypes.isCore(record)
                || EwarTypes.tuningOf(record.typeId()).isPresent()
                || TractorTypes.isEmitter(record.typeId())
                || dev.voidcraft.domain.hullfield.HullFieldTypes.isEmitter(record.typeId())
                || dev.voidcraft.domain.hullfield.CloakingDeviceTypes.isDevice(record.typeId())
                || dev.voidcraft.domain.weapon.personal.ArmoryRackTypes.isRack(record)
                || dev.voidcraft.domain.transporter.TransporterTypes.isPoweredType(record.typeId())
                || dev.voidcraft.domain.warp.WarpCoilTypes.isCoil(record)
                || dev.voidcraft.domain.warp.WarpDriveCoreTypes.kindOf(record).isPresent()
                || dev.voidcraft.domain.sensor.WarpScannerTypes.isScanner(record);
    }

    private static PowerPriority defaultPriority(ComponentRecord record) {
        if (dev.voidcraft.domain.weapon.personal.ArmoryRackTypes.isRack(record)) {
            // ADR-0149: an armory rack sheds first.
            return PowerPriority.LOW;
        }
        if (dev.voidcraft.domain.hullfield.HullFieldTypes.isEmitter(record.typeId())) {
            // ADR-0148: an emitter sheds with the shields it backs up.
            return PowerPriority.NORMAL;
        }
        if (dev.voidcraft.domain.hullfield.CloakingDeviceTypes.isDevice(record.typeId())) {
            return PowerPriority.HIGH;
        }
        if (dev.voidcraft.domain.warp.WarpCoilTypes.isCoil(record)
                || dev.voidcraft.domain.warp.WarpDriveCoreTypes.kindOf(record).isPresent()) {
            // ADR-0171: a warp coil sheds with the ship's ordinary systems; Engineering can raise it. ADR-0185: so
            // does a drive core.
            return PowerPriority.NORMAL;
        }
        if (dev.voidcraft.domain.transporter.TransporterTypes.isPoweredType(record.typeId())) {
            // ADR-0152: a transporter core and its buffers shed with the ship's ordinary systems.
            return PowerPriority.NORMAL;
        }
        if (ThrusterTypes.isActuatorType(record.typeId())
                || WeaponTypes.isMountType(record.typeId())
                || record.typeId().equals(PointDefenseTypes.MOUNT)
                || record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
            return PowerPriority.HIGH;
        }
        if (EwarTypes.tuningOf(record.typeId()).isPresent()) {
            // An emitter sheds in the same band as the arrays it works alongside. It is a sensor
            // decision in every respect but which direction it points, and a crew whose reactor is
            // struggling should lose its jamming and its scanning together rather than discover
            // that one of the two quietly outranked the guns.
            return PowerPriority.NORMAL;
        }
        if (SurveyInstrumentTypes.isInstrument(record.typeId())) {
            // A survey instrument sheds with the arrays it works beside (plan 8.4).
            return PowerPriority.NORMAL;
        }
        if (SensorTypes.tuningOf(record.typeId()).isPresent()) {
            // A sensor array sheds before weapons and after life support. Issue #35's whole
            // gameplay claim is that a ship which cannot power its sensors cannot see, so putting
            // arrays in the same band as the guns would make a brown-out silently blind a crew at
            // exactly the moment they most need the picture.
            return PowerPriority.NORMAL;
        }
        if (HullCameraTypes.tuningOf(record.typeId()).isPresent()) {
            return PowerPriority.NORMAL;
        }
        if (GravityGeneratorTypes.tuningOf(record).isPresent()) {
            // A gravity generator (ADR-0079) sheds with the arrays and cameras: losing the deck is a
            // consequence a crew can fight through, losing the air is not. Engineering can raise it.
            return PowerPriority.NORMAL;
        }
        if (ComputerCoreTypes.isCore(record)) {
            // A computer core (ADR-0136) sheds with the arrays and cameras: every console still works by hand
            // without it, so losing the computer is a consequence a crew can fight through. Engineering can raise it.
            return PowerPriority.NORMAL;
        }
        if (record.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)
                || record.typeId().equals(AtmosphereTypes.DOOR)
                || record.typeId().equals(AtmosphereTypes.AIRLOCK_CONTROLLER)) {
            // PowerPriority.CRITICAL's own definition is "life-support and other loads that shed
            // only after every other band is gone". Anything else here would mean a ship browns out
            // its own air before its weapons.
            return PowerPriority.CRITICAL;
        }
        return PowerPriority.NORMAL;
    }

    private record JournalKey(
            PowerDegradeReason degrade, int shed, int isolated, boolean solvable) {
    }

    /**
     * One ship's actuators split by whether they can draw watts this tick.
     *
     * @param drawing operational actuators, which become attached demand
     * @param unpowerable inoperative or destroyed actuators, whose fraction is driven to zero
     */
    private record ActuatorLoads(List<ComponentRecord> drawing, List<ComponentRecord> unpowerable) {
    }
}
