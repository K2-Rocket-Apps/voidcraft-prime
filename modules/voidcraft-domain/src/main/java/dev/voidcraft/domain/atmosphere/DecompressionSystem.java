package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionEntityEffect;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Server-authoritative decompression effects and powered configurable automatic bulkheads.
 *
 * <p>P3 only stages crew requests and declares bounded motor demand. P6 reads the immutable P4
 * topology, P5 power allocation, P1 ship frame, and Issue #29 gas result; it applies entity
 * velocity changes through an engine-neutral adapter and stages door state. P8 alone mutates door
 * components. No client decides a force or a closure.
 */
@CalledOn(ThreadRole.GAME)
public final class DecompressionSystem
        implements ShipLifecycleListener, DecompressionViewSource, DoorCommandPort,
                DoorOverridePort, DoorOutcomePort {

    /** The most door decisions kept per ship for Damage Control, newest last. */
    public static final int RETAINED_BULKHEADS = 8;

    private final ComponentRegistry components;
    private final CompartmentTopologySource topology;
    private final DoorMutationPort topologyMutations;
    private final CompartmentAtmosphereSystem atmosphere;
    private final PowerAllocationSystem allocation;
    private final ShipStatePort shipState;
    private final DecompressionEntityPort entities;
    private final DecompressionTuning tuning;
    private final ExteriorAirPort exteriorAir;
    private java.util.function.BiPredicate<ShipKey, BlockCell> mechanicalInterlock = (ship, cell) -> true;

    /** The fitted bay's interior hatch may open only while its outside leaves are sealed and at rest. */
    public void setMechanicalInterlock(java.util.function.BiPredicate<ShipKey, BlockCell> interlock) {
        mechanicalInterlock = Objects.requireNonNull(interlock, "interlock");
    }
    private final Map<ShipKey, ShipWork> ships = new LinkedHashMap<>();

    public DecompressionSystem(
            ComponentRegistry components,
            CompartmentTopologySource topology,
            DoorMutationPort topologyMutations,
            CompartmentAtmosphereSystem atmosphere,
            PowerAllocationSystem allocation,
            ShipStatePort shipState,
            DecompressionEntityPort entities,
            DecompressionTuning tuning) {
        this(components, topology, topologyMutations, atmosphere, allocation, shipState, entities,
                tuning, ExteriorAirPort.VACUUM);
    }

    /** As above, with the pressure outside the vacuum-facing doors supplied (open air when landed). */
    public DecompressionSystem(
            ComponentRegistry components,
            CompartmentTopologySource topology,
            DoorMutationPort topologyMutations,
            CompartmentAtmosphereSystem atmosphere,
            PowerAllocationSystem allocation,
            ShipStatePort shipState,
            DecompressionEntityPort entities,
            DecompressionTuning tuning,
            ExteriorAirPort exteriorAir) {
        this.exteriorAir = Objects.requireNonNull(exteriorAir, "exteriorAir");
        this.components = Objects.requireNonNull(components, "components");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.topologyMutations = Objects.requireNonNull(topologyMutations, "topologyMutations");
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.entities = Objects.requireNonNull(entities, "entities");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    public DecompressionTuning tuning() {
        return tuning;
    }

    /**
     * Stage a non-coalescing Damage Control station request.
     *
     * <p>Two phases are declared, and the second one is the airlock's. A crew request arrives in
     * P3 and is decided by the same tick's P6; a cycle's request is <em>produced</em> by P6, because
     * "the lock has finished pumping down" is a fact only that tick's gas solve knows, and it is
     * decided by the next tick's P6. Both are the same staging call into the same queue — what
     * differs is only which tick's decision picks it up, which is exactly the one-tick latency a
     * console already has between pressing a key and the door moving. Giving the cycle its own
     * parallel intake would have been a second door path, which ADR-0035 exists to prevent.
     */
    @CalledIn({TickPhase.P3_INGEST_COMMANDS, TickPhase.P6_SOLVE_SYSTEMS})
    @Override
    public DoorRequestResult requestDoor(
            ShipHandle ship, ComponentKey door, DoorControlCommand command, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = ships.get(ship.ship());
        if (work == null || work.handle == null) {
            return DoorRequestResult.refused(DoorRequestFault.SHIP_UNKNOWN);
        }
        if (!work.handle.epoch().equals(ship.epoch())) {
            return DoorRequestResult.refused(DoorRequestFault.EPOCH_SUPERSEDED);
        }
        if (work.lifecycle != ShipLifecycleState.ACTIVE) {
            return DoorRequestResult.refused(DoorRequestFault.SHIP_NOT_ACTIVE);
        }
        ComponentResult<ComponentRecord> found = components.get(door, ship.ship());
        if (!found.isAvailable()) {
            return DoorRequestResult.refused(DoorRequestFault.COMPONENT_UNKNOWN);
        }
        ComponentRecord record = found.orElseThrow();
        if (!AtmosphereTypes.DOOR.equals(record.typeId())) {
            return DoorRequestResult.refused(DoorRequestFault.NOT_A_DOOR);
        }
        if (command == DoorControlCommand.AUTOMATIC) {
            CompartmentPublishedView view = topology.published(ship.ship()).orElse(null);
            if (!usable(view)) {
                return DoorRequestResult.refused(DoorRequestFault.TOPOLOGY_UNAVAILABLE);
            }
            CompartmentConnection connection = connectionAt(view, record.placement().cell());
            if (connection == null || !connection.bulkheadCapable()) {
                return DoorRequestResult.refused(DoorRequestFault.AUTOMATIC_REQUIRES_BULKHEAD);
            }
        }
        if (work.requests.size() >= tuning.maximumBulkheadActionsPerShip()) {
            return DoorRequestResult.refused(DoorRequestFault.QUEUE_FULL);
        }
        if (command == DoorControlCommand.OPEN) {
            PressureInterlock interlock = interlockAt(ship.ship(), record, false);
            if (interlock.refused() || !mechanicalInterlock.test(ship.ship(), record.placement().cell())) {
                return DoorRequestResult.refused(DoorRequestFault.PRESSURE_INTERLOCK);
            }
        }
        work.requests.add(new DoorRequest(door, command, tick, false, false, null));
        return DoorRequestResult.accepted();
    }

    /** Stage one leaf of a bay drive. Its motor is supplied at the common bay consumer. */
    public DoorRequestResult requestBayLeaf(ShipHandle ship, ComponentKey door, DoorControlCommand command,
            ComponentKey drive, TickStamp tick) {
        var work = live(ship);
        ComponentRecord record = components.get(door, ship.ship()).value().orElse(null);
        if (work == null || record == null || !AtmosphereTypes.BAY_LEAF.equals(record.typeId())) {
            return DoorRequestResult.refused(DoorRequestFault.COMPONENT_UNKNOWN);
        }
        if (work.requests.stream().anyMatch(request -> request.door().equals(door))) {
            return DoorRequestResult.accepted();
        }
        if (work.requests.size() >= tuning.maximumBulkheadActionsPerShip()) {
            return DoorRequestResult.refused(DoorRequestFault.QUEUE_FULL);
        }
        work.requests.add(new DoorRequest(door, command, tick, false, false, drive));
        return DoorRequestResult.accepted();
    }

    /**
     * Stage a crew member's presence at an automatic door (Issue #279, ADR-0049 D8): open it for someone
     * who walked up to it, or close it behind them once they have gone. The door stays on its automatic
     * policy either way; a door on a manual policy is left exactly as it is.
     *
     * <p>Every other stage of the door path applies: the ship's lifecycle, the per-ship action queue, the
     * pressure interlock on opening (decided again against P6's clean topology), the motor's watts, and a
     * closing leaf is refused while someone stands in it. What a presence cannot do is change a door's
     * policy: that stays a Damage Control command or a crew member's own hand on the door.
     *
     * @param ship the incarnation
     * @param door the door component
     * @param open true to open it for someone arriving, false to close it behind someone gone
     * @param tick the ingesting tick
     * @return acceptance, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public DoorRequestResult requestPresence(ShipHandle ship, ComponentKey door, boolean open, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = ships.get(ship.ship());
        if (work == null || work.handle == null) {
            return DoorRequestResult.refused(DoorRequestFault.SHIP_UNKNOWN);
        }
        if (!work.handle.epoch().equals(ship.epoch())) {
            return DoorRequestResult.refused(DoorRequestFault.EPOCH_SUPERSEDED);
        }
        if (work.lifecycle != ShipLifecycleState.ACTIVE) {
            return DoorRequestResult.refused(DoorRequestFault.SHIP_NOT_ACTIVE);
        }
        ComponentResult<ComponentRecord> found = components.get(door, ship.ship());
        if (!found.isAvailable()) {
            return DoorRequestResult.refused(DoorRequestFault.COMPONENT_UNKNOWN);
        }
        ComponentRecord record = found.orElseThrow();
        if (!AtmosphereTypes.DOOR.equals(record.typeId())) {
            return DoorRequestResult.refused(DoorRequestFault.NOT_A_DOOR);
        }
        if (open && (interlockAt(ship.ship(), record, false).refused()
                || !mechanicalInterlock.test(ship.ship(), record.placement().cell()))) {
            return DoorRequestResult.refused(DoorRequestFault.PRESSURE_INTERLOCK);
        }
        DoorControlCommand command = open ? DoorControlCommand.OPEN : DoorControlCommand.CLOSE;
        for (DoorRequest queued : work.requests) {
            if (queued.presence() && queued.door().equals(door) && queued.command() == command) {
                // Already asked and not yet decided (a topology still publishing holds the queue): asking
                // again would only fill the queue Damage Control's own keys share.
                return DoorRequestResult.accepted();
            }
        }
        if (work.requests.size() >= tuning.maximumBulkheadActionsPerShip()) {
            return DoorRequestResult.refused(DoorRequestFault.QUEUE_FULL);
        }
        work.requests.add(new DoorRequest(door, command, tick, false, true, null));
        return DoorRequestResult.accepted();
    }

    /**
     * What the pressure interlock would decide about opening a door now, from the last published gas
     * solve: for telling a crew member why a door will not open, and how far apart its sides are. The
     * decision that moves the door is still taken in P6.
     *
     * @param ship the ship
     * @param door the door component
     * @return the decision, or {@link PressureInterlock#notEvaluated()} when the door or its topology is
     *     not known
     */
    public PressureInterlock interlockOf(ShipKey ship, ComponentKey door) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        ComponentResult<ComponentRecord> found = components.get(door, ship);
        if (!found.isAvailable() || !AtmosphereTypes.isAtmosphereType(found.orElseThrow().typeId())) {
            return PressureInterlock.notEvaluated();
        }
        return interlockAt(ship, found.orElseThrow(), false);
    }

    /**
     * Whether a door's doorway touches the exterior, by the last topology published: a door that opens the
     * hull. A crew member's hand or presence does not open one; that is an airlock's work, and the
     * exterior-access entitlement's (ADR-0049 D6). A door whose doorway the topology has not published is
     * not known to open the hull.
     *
     * @param ship the ship
     * @param door the door component
     * @return true when the door's connection also touches exterior air
     */
    public boolean opensHull(ShipKey ship, ComponentKey door) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        ComponentResult<ComponentRecord> found = components.get(door, ship);
        if (!found.isAvailable() || !AtmosphereTypes.isAtmosphereType(found.orElseThrow().typeId())) {
            return false;
        }
        CompartmentConnection connection =
                connectionAt(topology.published(ship).orElse(null), found.orElseThrow().placement().cell());
        return connection != null && connection.vacuum();
    }

    /**
     * Stage a manual override: open one door across whatever differential it has.
     *
     * <p>The override is a hand crank, so it reserves no watts and is not refused for want of
     * them. That is the whole point of it: the ship it exists for is the one whose reactor is out,
     * and a "manual" override that needed the power bus would be a door that works exactly when
     * nobody needs it to.
     *
     * <p>It bypasses the pressure interlock and nothing else. Every other stage of the ADR-0018
     * pipeline still runs in front of it, the P8 commit is still revision-fenced, and the gas that
     * then moves is the ordinary ADR-0034 flow through an open aperture — the override creates no
     * gas, destroys none, and is audited by actor like any other command.
     *
     * @param ship the incarnation
     * @param door the door component
     * @param tick the ingesting tick
     * @return acceptance, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    @Override
    public DoorRequestResult overrideDoor(ShipHandle ship, ComponentKey door, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = ships.get(ship.ship());
        if (work == null || work.handle == null) {
            return DoorRequestResult.refused(DoorRequestFault.SHIP_UNKNOWN);
        }
        if (!work.handle.epoch().equals(ship.epoch())) {
            return DoorRequestResult.refused(DoorRequestFault.EPOCH_SUPERSEDED);
        }
        if (work.lifecycle != ShipLifecycleState.ACTIVE) {
            return DoorRequestResult.refused(DoorRequestFault.SHIP_NOT_ACTIVE);
        }
        ComponentResult<ComponentRecord> found = components.get(door, ship.ship());
        if (!found.isAvailable()) {
            return DoorRequestResult.refused(DoorRequestFault.COMPONENT_UNKNOWN);
        }
        if (!AtmosphereTypes.DOOR.equals(found.orElseThrow().typeId())) {
            return DoorRequestResult.refused(DoorRequestFault.NOT_A_DOOR);
        }
        if (work.requests.size() >= tuning.maximumBulkheadActionsPerShip()) {
            return DoorRequestResult.refused(DoorRequestFault.QUEUE_FULL);
        }
        if (!mechanicalInterlock.test(ship.ship(), found.orElseThrow().placement().cell())) {
            return DoorRequestResult.refused(DoorRequestFault.PRESSURE_INTERLOCK);
        }
        work.requests.add(new DoorRequest(door, DoorControlCommand.OPEN, tick, true, false, null));
        return DoorRequestResult.accepted();
    }

    /** Reserve this tick's motor watts for manual work and automatic retries. */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareBulkheadDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = live(ship);
        if (work == null || tick.equals(work.lastDeclared)) {
            return;
        }
        work.lastDeclared = tick;
        LinkedHashSet<ComponentKey> demand = new LinkedHashSet<>(work.motorDemand);
        for (DoorRequest request : work.requests) {
            // An override is a hand crank and declares nothing; an automatic policy change moves no
            // motor by itself. Everything else is a commanded movement, so it reserves.
            if (request.command() != DoorControlCommand.AUTOMATIC && !request.override() && request.drive() == null) {
                demand.add(request.door());
            }
        }
        int count = 0;
        for (ComponentKey door : demand) {
            if (count++ >= tuning.maximumBulkheadActionsPerShip()) {
                break;
            }
            allocation.reserveTransient(ship, door, tuning.bulkheadMotorWatts());
        }
    }

    /** Derive sources, apply bounded entity effects, and stage bulkhead outcomes. */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public Optional<DecompressionShipView> solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = live(ship);
        if (work == null) {
            return Optional.empty();
        }
        if (tick.equals(work.lastSolved) && work.last != null) {
            return Optional.of(work.last);
        }
        work.lastSolved = tick;
        work.staged.clear();
        work.failedOriginals.clear();
        CompartmentPublishedView view = topology.published(ship.ship()).orElse(null);
        if (view == null) {
            return Optional.of(degrade(work, tick, 0L, DecompressionDegradeReason.NO_TOPOLOGY));
        }
        if (!view.ownershipValid()) {
            return Optional.of(degrade(
                    work, tick, view.topologyVersion(), DecompressionDegradeReason.OWNERSHIP_INVALID));
        }
        if (view.dirty()) {
            return Optional.of(degrade(
                    work, tick, view.topologyVersion(), DecompressionDegradeReason.TOPOLOGY_DIRTY));
        }
        if (work.lastTopologyVersion >= 0L
                && view.topologyVersion() < work.lastTopologyVersion) {
            return Optional.of(degrade(
                    work,
                    tick,
                    view.topologyVersion(),
                    DecompressionDegradeReason.STALE_TOPOLOGY_VERSION));
        }
        ShipResult<ShipFrame> frameResult = shipState.frameOf(ship);
        if (!frameResult.isAvailable()) {
            return Optional.of(degrade(
                    work, tick, view.topologyVersion(), DecompressionDegradeReason.FRAME_UNAVAILABLE));
        }
        ShipFrame frame = frameResult.orElseThrow();
        AtmosphereShipView gasView = atmosphere.last(ship.ship()).orElse(null);
        if (gasView == null) {
            return Optional.of(degrade(
                    work,
                    tick,
                    view.topologyVersion(),
                    DecompressionDegradeReason.ATMOSPHERE_UNAVAILABLE));
        }
        if (!gasView.solvable()) {
            return Optional.of(degrade(
                    work,
                    tick,
                    view.topologyVersion(),
                    DecompressionDegradeReason.ATMOSPHERE_DEGRADED));
        }
        if (gasView.topologyVersion() != view.topologyVersion()) {
            return Optional.of(degrade(
                    work,
                    tick,
                    view.topologyVersion(),
                    DecompressionDegradeReason.STALE_ATMOSPHERE_VERSION));
        }
        work.lastTopologyVersion = view.topologyVersion();
        SourceBatch sourceBatch = sources(view, work);
        EffectBatch effectBatch = applyEffects(ship, frame, view, sourceBatch.sources());
        BulkheadBatch bulkheadBatch = bulkheads(ship, frame, view, sourceBatch.sources(), work);
        List<DamageControlTask> tasks = tasks(sourceBatch.sources(), bulkheadBatch.statuses());
        publish(
                work,
                tick,
                view.topologyVersion(),
                DecompressionDegradeReason.NONE,
                sourceBatch.sources(),
                effectBatch.effects(),
                bulkheadBatch.statuses(),
                tasks,
                effectBatch.candidatesExamined(),
                sourceBatch.exhausted(),
                effectBatch.exhausted(),
                bulkheadBatch.exhausted());
        return Optional.of(work.last);
    }

    /** Commit P6's final per-component door states through the topology-owned registry path. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commit(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = live(ship);
        if (work == null || work.staged.isEmpty()) {
            return 0;
        }
        int committed = 0;
        Set<ComponentKey> failed = new LinkedHashSet<>();
        work.failedOriginals.clear();
        for (Map.Entry<ComponentKey, StagedDoor> entry : List.copyOf(work.staged.entrySet())) {
            StagedDoor staged = entry.getValue();
            if (topologyMutations.setDoorControl(
                            ship,
                            entry.getKey(),
                            staged.expectedRevision(),
                            staged.next(),
                            tick)
                    .isAvailable()) {
                committed++;
            } else {
                failed.add(entry.getKey());
                work.failedOriginals.put(entry.getKey(), staged.original());
            }
        }
        work.staged.clear();
        if (!failed.isEmpty()) {
            reconcileCommitFailures(work, failed, tick);
        }
        return committed;
    }

    /**
     * What this system last decided about one door cell.
     *
     * <p>Read from the published view rather than from staged state, so a caller learns what the
     * crew and the diagnostics were told rather than what was about to be tried.
     *
     * @param ship the ship
     * @param cell the door cell
     * @return the outcome, or empty when nothing has decided this door yet
     */
    @Override
    public Optional<BulkheadOutcome> lastDoorOutcome(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        ShipWork work = ships.get(ship);
        if (work == null || work.last == null) {
            return Optional.empty();
        }
        for (BulkheadStatus status : work.last.bulkheads()) {
            if (status.cell().equals(cell)) {
                return Optional.of(status.outcome());
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<DecompressionShipView> last(ShipKey ship) {
        ShipWork work = ships.get(Objects.requireNonNull(ship, "ship"));
        return work == null ? Optional.empty() : Optional.ofNullable(work.last);
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ships.remove(ship);
            return;
        }
        ShipWork work = ships.computeIfAbsent(ship, ignored -> new ShipWork());
        work.handle = transition.after();
        work.lifecycle = transition.to();
        if (transition.runsLifecycleFence()) {
            work.requests.clear();
            work.staged.clear();
            work.failedOriginals.clear();
            work.motorDemand.clear();
            work.lastDeclared = null;
            work.lastSolved = null;
            work.lastTopologyVersion = -1L;
            work.sourceCursor = 0;
            work.last = null;
            work.material = null;
            work.doors.clear();
        }
    }

    /**
     * The doors this system has decided about most recently, each with its door's state now.
     *
     * <p>A published view carries a door only on the tick it was acted on, so a console reading it
     * showed a sealed bulkhead for one tick and then "no bulkheads" while the door stayed shut
     * against vacuum (ADR-0068). This keeps the last {@value #RETAINED_BULKHEADS} decisions, newest
     * last, and answers each with the door's committed open state and control mode read from the
     * registry now; a door that no longer exists is left out.
     *
     * @param ship the ship
     * @return at most {@value #RETAINED_BULKHEADS} doors, oldest decision first
     */
    public List<BulkheadStatus> retainedBulkheads(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShipWork work = ships.get(ship);
        if (work == null || work.doors.isEmpty()) {
            return List.of();
        }
        List<BulkheadStatus> doors = new ArrayList<>(work.doors.size());
        for (BulkheadStatus decided : work.doors.values()) {
            ComponentRecord record = door(ship, decided.component());
            if (record == null || !(record.extension().orElse(null) instanceof DoorExtension now)) {
                continue;
            }
            doors.add(new BulkheadStatus(decided.component(), record.placement().cell(), now.controlMode(),
                    now.open(), decided.outcome(), decided.connection(), decided.demandWatts(),
                    decided.servedWatts()));
        }
        return List.copyOf(doors);
    }

    private SourceBatch sources(CompartmentPublishedView view, ShipWork work) {
        CompartmentAtmosphereSystem.ActiveConnectionPage active =
                atmosphere.activeConnectionPage(
                        view.ship(), work.sourceCursor, tuning.maximumSourcesPerShip());
        List<DecompressionSource> sources = new ArrayList<>();
        if (active.ids().isEmpty()) {
            work.sourceCursor = 0;
            return new SourceBatch(List.of(), false);
        }
        work.sourceCursor = active.nextCursor();
        double exterior = work.handle == null ? 0.0 : exteriorAir.pressurePascals(work.handle);
        for (ConnectionId id : active.ids()) {
            CompartmentConnection connection = view.connections().get(id);
            if (connection == null || !connection.open()) {
                continue;
            }
            PressureSides sides = pressureSides(view.ship(), connection, exterior);
            if (sides == null || sides.gradient() < tuning.minimumPressureGradientPascals()) {
                continue;
            }
            double severity = Math.min(
                    1.0,
                    (sides.gradient() - tuning.minimumPressureGradientPascals())
                            / (tuning.fullSeverityGradientPascals()
                                    - tuning.minimumPressureGradientPascals()));
            sources.add(new DecompressionSource(
                    connection.id(),
                    connection.kind(),
                    centroid(connection.cells()),
                    sides.high(),
                    sides.low(),
                    connection.vacuum(),
                    connection.areaCells(),
                    sides.gradient(),
                    severity));
        }
        return new SourceBatch(List.copyOf(sources), active.moreAvailable());
    }

    private EffectBatch applyEffects(
            ShipHandle ship,
            ShipFrame frame,
            CompartmentPublishedView view,
            List<DecompressionSource> sources) {
        Map<DecompressionEntityKey, AccumulatedEffect> accumulated = new LinkedHashMap<>();
        int examined = 0;
        boolean exhausted = false;
        for (DecompressionSource source : sources) {
            DecompressionCandidateBatch candidateBatch = entities.candidates(
                    ship,
                    frame,
                    source.position(),
                    tuning.effectRadiusMetres(),
                    tuning.maximumCandidatesPerSource());
            List<DecompressionEntitySnapshot> candidates = candidateBatch.candidates();
            examined += candidates.size();
            exhausted |= candidateBatch.budgetExhausted();
            for (DecompressionEntitySnapshot candidate : candidates) {
                Optional<CompartmentId> member;
                try {
                    member = view.lookup().compartmentAt(candidate.position().containingCell());
                } catch (IllegalArgumentException outsideCellRange) {
                    continue;
                }
                if (member.isEmpty() || !member.orElseThrow().equals(source.highPressureCompartment())) {
                    continue;
                }
                Optional<ModelVector> velocity =
                        DecompressionEffectMath.velocityChange(source, candidate, tuning);
                if (velocity.isEmpty()) {
                    continue;
                }
                AccumulatedEffect effect = accumulated.get(candidate.key());
                if (effect == null) {
                    if (accumulated.size() >= tuning.maximumEntityEffectsPerShip()) {
                        exhausted = true;
                        continue;
                    }
                    effect = new AccumulatedEffect(candidate);
                    accumulated.put(candidate.key(), effect);
                }
                effect.add(velocity.orElseThrow(), candidate.position().minus(source.position()).length());
            }
        }
        List<DecompressionEntityEffect> applied = new ArrayList<>();
        for (AccumulatedEffect effect : accumulated.values()) {
            ModelVector velocity = DecompressionEffectMath.clamp(
                    effect.velocity, tuning.maximumAggregateVelocityChangeMetresPerSecond());
            if (entities.applyVelocityChange(ship, frame, effect.entity.key(), velocity)) {
                applied.add(new DecompressionEntityEffect(
                        effect.entity.key(),
                        effect.entity.category(),
                        velocity,
                        effect.nearest,
                        effect.sources));
            }
        }
        return new EffectBatch(List.copyOf(applied), examined, exhausted);
    }

    private BulkheadBatch bulkheads(
            ShipHandle ship,
            ShipFrame frame,
            CompartmentPublishedView view,
            List<DecompressionSource> sources,
            ShipWork work) {
        List<BulkheadStatus> statuses = new ArrayList<>();
        LinkedHashSet<ComponentKey> nextDemand = new LinkedHashSet<>();
        Map<ComponentKey, DoorExtension> working = new LinkedHashMap<>();
        int actions = 0;
        for (DoorRequest request : List.copyOf(work.requests)) {
            if (actions >= tuning.maximumBulkheadActionsPerShip()) {
                break;
            }
            actions++;
            ComponentRecord record = door(ship.ship(), request.door());
            if (record == null) {
                continue;
            }
            DoorExtension before = extension(record, working);
            if (request.presence() && before.controlMode() != DoorControlMode.AUTOMATIC) {
                // Put on a manual policy since the presence was staged: a crew member's hand, or
                // Damage Control, has the door now, and walking past it changes nothing.
                continue;
            }
            DoorExtension desired = request.presence()
                    ? before.withOpen(request.command() == DoorControlCommand.OPEN)
                    : switch (request.command()) {
                        case OPEN -> before.withControlMode(DoorControlMode.MANUAL_OPEN);
                        case CLOSE -> before.withControlMode(DoorControlMode.MANUAL_CLOSED);
                        case AUTOMATIC -> before.withControlMode(DoorControlMode.AUTOMATIC);
                    };
            BulkheadOutcome success = request.presence()
                    ? (request.command() == DoorControlCommand.OPEN
                            ? BulkheadOutcome.PRESENCE_OPENED : BulkheadOutcome.PRESENCE_CLOSED)
                    : switch (request.command()) {
                        case OPEN -> BulkheadOutcome.MANUAL_OPEN;
                        case CLOSE -> BulkheadOutcome.MANUAL_CLOSED;
                        case AUTOMATIC -> BulkheadOutcome.AUTOMATIC_ARMED;
                    };
            applyDoorDecision(
                    ship, frame, view, record, before, desired, success, request.override(), request.drive(),
                    statuses, nextDemand, working, work);
        }
        work.requests.clear();

        for (DecompressionSource source : sources) {
            if (source.pressureGradientPascals() < tuning.bulkheadTriggerGradientPascals()) {
                continue;
            }
            CompartmentConnection connection = view.connections().get(source.connection());
            if (connection == null || !connection.bulkheadCapable() || !connection.open()) {
                continue;
            }
            for (BlockCell cell : connection.cells()) {
                if (actions >= tuning.maximumBulkheadActionsPerShip()) {
                    work.motorDemand.clear();
                    work.motorDemand.addAll(nextDemand);
                    return new BulkheadBatch(List.copyOf(statuses), true);
                }
                ComponentRecord record = doorAt(ship.ship(), cell);
                if (record == null) {
                    continue;
                }
                DoorExtension before = extension(record, working);
                if (before.controlMode() != DoorControlMode.AUTOMATIC || !before.open()) {
                    continue;
                }
                actions++;
                applyDoorDecision(
                        ship,
                        frame,
                        view,
                        record,
                        before,
                        before.withOpen(false),
                        BulkheadOutcome.AUTOMATIC_CLOSED,
                        false, null,
                        statuses,
                        nextDemand,
                        working,
                        work);
            }
        }
        work.motorDemand.clear();
        work.motorDemand.addAll(nextDemand);
        return new BulkheadBatch(List.copyOf(statuses), false);
    }

    private void applyDoorDecision(
            ShipHandle ship,
            ShipFrame frame,
            CompartmentPublishedView view,
            ComponentRecord record,
            DoorExtension before,
            DoorExtension desired,
            BulkheadOutcome success,
            boolean override, ComponentKey drive,
            List<BulkheadStatus> statuses,
            Set<ComponentKey> nextDemand,
            Map<ComponentKey, DoorExtension> working,
            ShipWork work) {
        CompartmentConnection connection = connectionAt(view, record.placement().cell());
        boolean movement = before.open() != desired.open();
        boolean opening = movement && desired.open();
        // An override is a hand crank: it moves the door without the motor, so it declares no
        // demand and cannot be refused for want of watts. It is still refused by a destroyed door,
        // because a crank turns a mechanism that is no longer there.
        int demand = movement && !override ? tuning.bulkheadMotorWatts() : 0;
        int served = drive == null ? servedWatts(ship.ship(), record.key(), demand)
                : allocation.last(ship.ship()).map(supply -> supply.consumers().get(
                        dev.voidcraft.model.power.PowerNodeId.ofComponent(drive)))
                        .map(share -> Math.min(demand, share.served())).orElse(0);
        // A door whose cluster the topology did not publish opens with no decision, and that is
        // deliberate rather than a gap. A published cluster needs at least two sides; one that has
        // fewer is a door with air on one side and structure on the other, so opening it moves no
        // gas between anything and there is nothing for an interlock to refuse. Failing closed here
        // would instead make such a door permanently unopenable for a safety it cannot buy.
        PressureInterlock interlock = opening && connection != null
                ? DoorInterlock.evaluate(
                        connection,
                        endpoint -> pressureOf(ship.ship(), endpoint),
                        exteriorAir.pressurePascals(ship),
                        tuning.pressureInterlockThresholdPascals(),
                        override)
                : PressureInterlock.notEvaluated();
        BulkheadOutcome outcome = success;
        DoorExtension accepted = desired;
        if (desired.controlMode() == DoorControlMode.AUTOMATIC
                && (connection == null || !connection.bulkheadCapable())) {
            accepted = before;
            outcome = BulkheadOutcome.NOT_BULKHEAD;
        } else if (movement && unavailable(record.operatingState())) {
            accepted = before;
            outcome = BulkheadOutcome.DAMAGED;
        } else if (interlock.refused()
                || opening && !mechanicalInterlock.test(ship.ship(), record.placement().cell())) {
            // The authoritative decision, retaken against this tick's clean topology and the gas
            // solve that matches it. The P3 intake answered from the last published solve so a
            // console heard at once; this is the one that decides whether the aperture moves.
            accepted = before;
            outcome = BulkheadOutcome.PRESSURE_INTERLOCK;
        } else if (demand > 0 && served < demand) {
            accepted = before;
            outcome = BulkheadOutcome.UNPOWERED;
            if (drive == null) {
                nextDemand.add(record.key());
            }
        } else if (demand > 0 && desired.open() == false
                && entities.bulkheadObstructed(ship, frame, record.placement().cell())) {
            accepted = before;
            outcome = BulkheadOutcome.OBSTRUCTED;
            if (drive == null) {
                nextDemand.add(record.key());
            }
        }
        working.put(record.key(), accepted);
        DoorExtension original = (DoorExtension) record.extension().orElseThrow();
        if (!accepted.equals(original)) {
            work.staged.put(
                    record.key(), new StagedDoor(accepted, record.revision(), original));
        } else {
            work.staged.remove(record.key());
        }
        statuses.add(new BulkheadStatus(
                record.key(),
                record.placement().cell(),
                accepted.controlMode(),
                accepted.open(),
                outcome,
                Optional.ofNullable(connection).map(CompartmentConnection::id),
                demand,
                served));
    }

    /**
     * The interlock's answer for one door, read from whatever the last solve published.
     *
     * <p>Used by the P3 intake alone, so a console is told at once rather than a tick later. It is
     * deliberately permissive when it cannot price the room: a topology that is dirty this instant
     * is the ordinary consequence of someone breaking a block, and refusing every door on the ship
     * until it settles would make hull repair a lockout. The authoritative decision is retaken in
     * {@code applyDoorDecision} against a clean view, which is the one that decides.
     *
     * @param ship the ship
     * @param record the door component
     * @param override whether a manual override is forcing this door
     * @return the decision, or {@code notEvaluated} when nothing could be priced
     */
    private PressureInterlock interlockAt(
            ShipKey ship, ComponentRecord record, boolean override) {
        CompartmentPublishedView view = topology.published(ship).orElse(null);
        if (!usable(view)) {
            return PressureInterlock.notEvaluated();
        }
        CompartmentConnection connection = connectionAt(view, record.placement().cell());
        if (connection == null) {
            return PressureInterlock.notEvaluated();
        }
        ShipWork work = ships.get(ship);
        double exterior = work == null || work.handle == null
                ? 0.0
                : exteriorAir.pressurePascals(work.handle);
        return DoorInterlock.evaluate(
                connection,
                endpoint -> pressureOf(ship, endpoint),
                exterior,
                tuning.pressureInterlockThresholdPascals(),
                override);
    }

    /** One compartment's published pressure; a room nothing has priced reads as vacuum. */
    private double pressureOf(ShipKey ship, CompartmentId compartment) {
        return atmosphere.status(ship, compartment)
                .map(CompartmentAtmosphereStatus::pressurePascals)
                .orElse(0.0);
    }

    private int servedWatts(ShipKey ship, ComponentKey door, int demand) {
        if (demand == 0) {
            return 0;
        }
        PowerAllocationView view = allocation.last(ship).orElse(null);
        if (view == null) {
            return 0;
        }
        PowerConsumerShare share = view.attached().get(door);
        return share == null ? 0 : Math.min(demand, share.served());
    }

    private List<DamageControlTask> tasks(
            List<DecompressionSource> sources, List<BulkheadStatus> bulkheads) {
        List<DamageControlTask> tasks = new ArrayList<>();
        for (DecompressionSource source : sources) {
            if (tasks.size() >= tuning.maximumDamageControlTasksPerShip()) {
                break;
            }
            tasks.add(new DamageControlTask(
                    source.vacuum()
                            ? DamageControlTaskKind.SEAL_BREACH
                            : DamageControlTaskKind.ISOLATE_PRESSURE_PATH,
                    source.position().containingCell(),
                    Optional.of(source.connection()),
                    Optional.empty(),
                    source.severity()));
        }
        for (BulkheadStatus bulkhead : bulkheads) {
            if (tasks.size() >= tuning.maximumDamageControlTasksPerShip()) {
                break;
            }
            DamageControlTaskKind kind = switch (bulkhead.outcome()) {
                case OBSTRUCTED -> DamageControlTaskKind.CLEAR_BULKHEAD;
                case UNPOWERED -> DamageControlTaskKind.RESTORE_BULKHEAD_POWER;
                case DAMAGED -> DamageControlTaskKind.REPAIR_BULKHEAD;
                default -> null;
            };
            if (kind != null) {
                tasks.add(new DamageControlTask(
                        kind,
                        bulkhead.cell(),
                        bulkhead.connection(),
                        Optional.of(bulkhead.component()),
                        1.0));
            }
        }
        return List.copyOf(tasks);
    }

    /**
     * P9 and diagnostics read {@link #last}, after P8. A failed optimistic mutation therefore
     * replaces P6's provisional success with the state that actually survived the commit race.
     */
    private void reconcileCommitFailures(
            ShipWork work, Set<ComponentKey> failed, TickStamp tick) {
        DecompressionShipView prior = work.last;
        if (prior == null) {
            return;
        }
        List<BulkheadStatus> corrected = new ArrayList<>(prior.bulkheads().size());
        for (BulkheadStatus status : prior.bulkheads()) {
            if (!failed.contains(status.component())) {
                corrected.add(status);
                continue;
            }
            ComponentResult<ComponentRecord> current =
                    components.get(status.component(), prior.ship());
            DoorExtension retained = work.failedOriginals.get(status.component());
            BulkheadOutcome outcome = BulkheadOutcome.COMMIT_CONFLICT;
            if (current.isAvailable()) {
                ComponentRecord record = current.orElseThrow();
                retained = (DoorExtension) record.extension().orElse(retained);
                if (unavailable(record.operatingState())) {
                    outcome = BulkheadOutcome.DAMAGED;
                }
            }
            if (retained == null) {
                retained = new DoorExtension(status.open(), status.controlMode());
            }
            corrected.add(new BulkheadStatus(
                    status.component(),
                    status.cell(),
                    retained.controlMode(),
                    retained.open(),
                    outcome,
                    status.connection(),
                    status.demandWatts(),
                    status.servedWatts()));
        }
        List<DamageControlTask> correctedTasks = tasks(prior.sources(), corrected);
        publish(
                work,
                tick,
                prior.topologyVersion(),
                prior.degrade(),
                prior.sources(),
                prior.entityEffects(),
                corrected,
                correctedTasks,
                prior.candidatesExamined(),
                prior.sourceBudgetExhausted(),
                prior.entityBudgetExhausted(),
                prior.bulkheadBudgetExhausted());
        work.failedOriginals.clear();
    }

    /**
     * The high side and the gradient of one aperture. The exterior side of a vacuum-facing one is
     * at {@code exteriorPascals}: zero in space, the atmosphere when landed. Gas only ever leaves,
     * as in the flow solve, so a room at or under the exterior has no gradient and no source.
     */
    private PressureSides pressureSides(
            ShipKey ship, CompartmentConnection connection, double exteriorPascals) {
        CompartmentId high = null;
        CompartmentId low = null;
        double highPressure = -1.0;
        double lowPressure = connection.vacuum() ? exteriorPascals : Double.POSITIVE_INFINITY;
        for (CompartmentId endpoint : connection.endpoints()) {
            Optional<CompartmentAtmosphereStatus> status = atmosphere.status(ship, endpoint);
            if (status.isEmpty()) {
                return null;
            }
            double pressure = status.orElseThrow().pressurePascals();
            if (pressure > highPressure) {
                highPressure = pressure;
                high = endpoint;
            }
            if (!connection.vacuum() && pressure < lowPressure) {
                lowPressure = pressure;
                low = endpoint;
            }
        }
        if (high == null) {
            return null;
        }
        Optional<CompartmentId> lowEndpoint = connection.vacuum()
                ? Optional.empty()
                : Optional.ofNullable(low);
        return new PressureSides(high, lowEndpoint, Math.max(0.0, highPressure - lowPressure));
    }

    private ComponentRecord door(ShipKey ship, ComponentKey key) {
        ComponentResult<ComponentRecord> found = components.get(key, ship);
        if (!found.isAvailable() || !AtmosphereTypes.isAtmosphereType(found.orElseThrow().typeId())) {
            return null;
        }
        return found.orElseThrow();
    }

    private ComponentRecord doorAt(ShipKey ship, BlockCell cell) {
        ComponentResult<List<ComponentRecord>> found = components.inRegion(ship, BlockRegion.of(cell));
        if (!found.isAvailable()) {
            return null;
        }
        for (ComponentRecord record : found.orElseThrow()) {
            if (AtmosphereTypes.DOOR.equals(record.typeId()) && record.placement().cell().equals(cell)) {
                return record;
            }
        }
        return null;
    }

    private static DoorExtension extension(
            ComponentRecord record, Map<ComponentKey, DoorExtension> working) {
        return working.getOrDefault(
                record.key(), (DoorExtension) record.extension().orElseThrow());
    }

    private static boolean unavailable(ComponentOperatingState state) {
        return state == ComponentOperatingState.INOPERATIVE
                || state == ComponentOperatingState.DESTROYED;
    }

    private static boolean usable(CompartmentPublishedView view) {
        return view != null && view.ownershipValid() && !view.dirty();
    }

    private static CompartmentConnection connectionAt(
            CompartmentPublishedView view, BlockCell cell) {
        if (view == null) {
            return null;
        }
        for (CompartmentConnection connection : view.connections().values()) {
            if (connection.cells().contains(cell)) {
                return connection;
            }
        }
        return null;
    }

    private static ModelPoint centroid(List<BlockCell> cells) {
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (BlockCell cell : cells) {
            x += cell.x() + 0.5;
            y += cell.y() + 0.5;
            z += cell.z() + 0.5;
        }
        return new ModelPoint(x / cells.size(), y / cells.size(), z / cells.size());
    }

    private ShipWork live(ShipHandle ship) {
        ShipWork work = ships.get(ship.ship());
        return work != null
                        && work.handle != null
                        && work.lifecycle == ShipLifecycleState.ACTIVE
                        && work.handle.epoch().equals(ship.epoch())
                ? work
                : null;
    }

    private DecompressionShipView degrade(
            ShipWork work,
            TickStamp tick,
            long topologyVersion,
            DecompressionDegradeReason reason) {
        work.requests.clear();
        work.staged.clear();
        work.failedOriginals.clear();
        work.motorDemand.clear();
        publish(
                work,
                tick,
                topologyVersion,
                reason,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                0,
                false,
                false,
                false);
        return work.last;
    }

    private void publish(
            ShipWork work,
            TickStamp tick,
            long topologyVersion,
            DecompressionDegradeReason reason,
            List<DecompressionSource> sources,
            List<DecompressionEntityEffect> effects,
            List<BulkheadStatus> bulkheads,
            List<DamageControlTask> tasks,
            int candidatesExamined,
            boolean sourceBudgetExhausted,
            boolean entityBudgetExhausted,
            boolean bulkheadBudgetExhausted) {
        for (BulkheadStatus status : bulkheads) {
            work.doors.remove(status.component());
            work.doors.put(status.component(), status);
            while (work.doors.size() > RETAINED_BULKHEADS) {
                work.doors.remove(work.doors.keySet().iterator().next());
            }
        }
        MaterialState material = new MaterialState(
                topologyVersion,
                reason,
                sources,
                effects,
                bulkheads,
                tasks,
                candidatesExamined,
                sourceBudgetExhausted,
                entityBudgetExhausted,
                bulkheadBudgetExhausted);
        if (!material.equals(work.material)) {
            work.stateVersion++;
            work.material = material;
        }
        work.last = new DecompressionShipView(
                work.handle.ship(),
                tick,
                topologyVersion,
                work.stateVersion,
                reason,
                sources,
                effects,
                bulkheads,
                tasks,
                candidatesExamined,
                sourceBudgetExhausted,
                entityBudgetExhausted,
                bulkheadBudgetExhausted);
    }

    /**
     * One staged crew request.
     *
     * @param override whether this request is a manual override of the pressure interlock; only
     *     ever true for an {@link DoorControlCommand#OPEN}, because the interlock has nothing to
     *     say about closing a door
     * @param presence whether this is a crew member's presence at an automatic door
     *     ({@link #requestPresence}): it moves the door and keeps its automatic policy
     */
    private record DoorRequest(
            ComponentKey door, DoorControlCommand command, TickStamp received, boolean override,
            boolean presence, ComponentKey drive) {
    }

    private record PressureSides(
            CompartmentId high, Optional<CompartmentId> low, double gradient) {
    }

    private record SourceBatch(List<DecompressionSource> sources, boolean exhausted) {
    }

    private record EffectBatch(
            List<DecompressionEntityEffect> effects, int candidatesExamined, boolean exhausted) {
    }

    private record BulkheadBatch(List<BulkheadStatus> statuses, boolean exhausted) {
    }

    private record StagedDoor(
            DoorExtension next,
            ComponentRevision expectedRevision,
            DoorExtension original) {
    }

    private record MaterialState(
            long topologyVersion,
            DecompressionDegradeReason reason,
            List<DecompressionSource> sources,
            List<DecompressionEntityEffect> effects,
            List<BulkheadStatus> bulkheads,
            List<DamageControlTask> tasks,
            int candidatesExamined,
            boolean sourceBudgetExhausted,
            boolean entityBudgetExhausted,
            boolean bulkheadBudgetExhausted) {
    }

    private static final class AccumulatedEffect {
        private final DecompressionEntitySnapshot entity;
        private ModelVector velocity = ModelVector.ZERO;
        private double nearest = Double.POSITIVE_INFINITY;
        private int sources;

        private AccumulatedEffect(DecompressionEntitySnapshot entity) {
            this.entity = entity;
        }

        private void add(ModelVector contribution, double distance) {
            velocity = velocity.plus(contribution);
            nearest = Math.min(nearest, distance);
            sources++;
        }
    }

    private static final class ShipWork {
        private ShipHandle handle;
        private ShipLifecycleState lifecycle = ShipLifecycleState.UNTRACKED;
        private final List<DoorRequest> requests = new ArrayList<>();
        private final LinkedHashSet<ComponentKey> motorDemand = new LinkedHashSet<>();
        private final LinkedHashMap<ComponentKey, StagedDoor> staged = new LinkedHashMap<>();
        private final LinkedHashMap<ComponentKey, DoorExtension> failedOriginals =
                new LinkedHashMap<>();
        private TickStamp lastDeclared;
        private TickStamp lastSolved;
        private DecompressionShipView last;
        private long lastTopologyVersion = -1L;
        private int sourceCursor;
        private long stateVersion;
        private MaterialState material;
        private final LinkedHashMap<ComponentKey, BulkheadStatus> doors = new LinkedHashMap<>();
    }
}
