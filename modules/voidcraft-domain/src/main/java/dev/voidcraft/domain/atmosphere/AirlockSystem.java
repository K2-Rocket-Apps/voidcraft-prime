package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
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
 * The authoritative airlock cycle: a small state machine per controller, over rooms it does not own.
 *
 * <p>An airlock is the reason a ship in vacuum has doors at all — you cannot walk into a pressurised
 * hull without venting it — and everything here exists to make that one sentence true without
 * cheating. The cycle never conjures or deletes gas: it moves moles between two compartments through
 * {@link CompartmentAtmosphereSystem#transfer}, which is conserving, so ADR-0034 D3's ledger closes
 * across a whole cycle with no new term. It never opens a door itself: it asks the same
 * {@link DoorCommandPort} a Damage Control station asks, so the revision-fenced P8 commit inside
 * {@code CompartmentTopologySystem} stays the one mutation path. And it never bypasses the pressure
 * interlock: it equalises until {@link DoorInterlock} says the door may open, which is why the
 * interlock and the cycle share one evaluation rather than two matching literals.
 *
 * <p><b>Work scales with cycles, not with ships.</b> A parked controller resolves no topology,
 * reads no pressure, and reserves no watts; it costs one map lookup and one status row. Everything
 * expensive — the layout resolution, the interlock, the pump — happens only for a lock that is
 * actually cycling, and there are single digits of those on ADR-0003's {@code ship-capital}.
 *
 * <p>Phases run in P6 and commit in P8. Door movements the cycle decides are staged into the door
 * intake and decided by the <em>next</em> tick's P6, which is the same one-tick latency a console
 * already has; see {@link DecompressionSystem#requestDoor}.
 */
@CalledOn(ThreadRole.GAME)
public final class AirlockSystem implements ShipLifecycleListener, AirlockCommandPort {

    private final ComponentRegistry components;
    private final CompartmentTopologySource topology;
    private final CompartmentAtmosphereSystem atmosphere;
    private final PowerAllocationSystem allocation;
    private final DoorCommandPort doors;
    private final DoorOutcomePort doorOutcomes;
    private final AirlockTuning tuning;
    private final double interlockThresholdPascals;
    private final ExteriorAirPort exteriorAir;
    private final Map<ShipKey, ShipWork> ships = new LinkedHashMap<>();

    /**
     * @param components the registry airlock controllers and doors live in
     * @param topology the published compartment view this system reads and never mutates
     * @param atmosphere the gas system the cycle prices rooms from and pumps through
     * @param allocation the P5 solver the pump's watts are reserved against
     * @param doors the one door intake; the cycle asks it exactly as a station does
     * @param doorOutcomes what the door system decided about a door last tick, so a cycle waiting
     *     on a door that will never move says why instead of reporting that it is advancing
     * @param tuning the airlock policy
     * @param interlockThresholdPascals the door rating the cycle equalises to, which must be the
     *     same number the door system refuses on —
     *     {@link DecompressionTuning#pressureInterlockThresholdPascals()}. It is passed as the one
     *     figure rather than as the whole record so that nothing in here can reach a motor budget
     *     or an entity category that belongs to decompression.
     */
    public AirlockSystem(
            ComponentRegistry components,
            CompartmentTopologySource topology,
            CompartmentAtmosphereSystem atmosphere,
            PowerAllocationSystem allocation,
            DoorCommandPort doors,
            DoorOutcomePort doorOutcomes,
            AirlockTuning tuning,
            double interlockThresholdPascals) {
        this(components, topology, atmosphere, allocation, doors, doorOutcomes, tuning,
                interlockThresholdPascals, ExteriorAirPort.VACUUM);
    }

    /**
     * As above, with the pressure outside the exterior door supplied. On a ship landed in open air
     * that is not vacuum, so a lock already at a safe pressure opens at once instead of pumping
     * down first; the door system must be given the same port so both judge the same differential.
     */
    public AirlockSystem(
            ComponentRegistry components,
            CompartmentTopologySource topology,
            CompartmentAtmosphereSystem atmosphere,
            PowerAllocationSystem allocation,
            DoorCommandPort doors,
            DoorOutcomePort doorOutcomes,
            AirlockTuning tuning,
            double interlockThresholdPascals,
            ExteriorAirPort exteriorAir) {
        this.exteriorAir = Objects.requireNonNull(exteriorAir, "exteriorAir");
        this.components = Objects.requireNonNull(components, "components");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.doors = Objects.requireNonNull(doors, "doors");
        this.doorOutcomes = Objects.requireNonNull(doorOutcomes, "doorOutcomes");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        if (!Double.isFinite(interlockThresholdPascals) || interlockThresholdPascals < 0.0) {
            throw new IllegalArgumentException(
                    "interlock rating must be finite and not negative, got "
                            + interlockThresholdPascals);
        }
        this.interlockThresholdPascals = interlockThresholdPascals;
        if (!tuning.reachesInterlock(interlockThresholdPascals)) {
            // A lock that pumped down to more than its own doors are rated for would equalise
            // forever and never open. Refusing the pair here is the only place both numbers meet.
            throw new IllegalArgumentException(
                    "evacuated pressure " + tuning.evacuatedPressurePascals()
                            + " Pa exceeds the interlock rating "
                            + interlockThresholdPascals + " Pa");
        }
    }

    /** The airlock policy this system was built with, for diagnostics that print the table. */
    public AirlockTuning tuning() {
        return tuning;
    }

    /** The door rating the cycle equalises to, in pascals. */
    public double interlockThresholdPascals() {
        return interlockThresholdPascals;
    }

    // ---------------------------------------------------------------- tick phases

    /**
     * P3: stage one crew request to cycle a lock.
     *
     * <p>A second request for the same controller in one tick replaces the first. The station kind
     * is an {@code ACTION} and does not coalesce, so both are admitted, both are audited, and both
     * reach here — but "cycle inward, no, outward" is one intention about one lock by the time the
     * tick is solved, and running the first one for a tick before abandoning it would open a door
     * nobody ended up asking for.
     *
     * @param ship the incarnation
     * @param controller the airlock controller component
     * @param side which door the cycle should work toward
     * @param tick the ingesting tick
     * @return acceptance, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    @Override
    public AirlockRequestResult requestCycle(
            ShipHandle ship, ComponentKey controller, AirlockSide side, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(controller, "controller");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = ships.get(ship.ship());
        if (work == null || work.handle == null) {
            return AirlockRequestResult.refused(AirlockRequestFault.SHIP_UNKNOWN);
        }
        if (!work.handle.epoch().equals(ship.epoch())) {
            return AirlockRequestResult.refused(AirlockRequestFault.EPOCH_SUPERSEDED);
        }
        if (work.lifecycle != ShipLifecycleState.ACTIVE) {
            return AirlockRequestResult.refused(AirlockRequestFault.SHIP_NOT_ACTIVE);
        }
        ComponentResult<ComponentRecord> found = components.get(controller, ship.ship());
        if (!found.isAvailable()) {
            return AirlockRequestResult.refused(AirlockRequestFault.COMPONENT_UNKNOWN);
        }
        if (!AtmosphereTypes.AIRLOCK_CONTROLLER.equals(found.orElseThrow().typeId())) {
            return AirlockRequestResult.refused(AirlockRequestFault.NOT_AN_AIRLOCK_CONTROLLER);
        }
        if (!work.requests.containsKey(controller)
                && work.requests.size() >= tuning.maximumAirlocksPerShip()) {
            return AirlockRequestResult.refused(AirlockRequestFault.QUEUE_FULL);
        }
        work.requests.put(controller, side);
        return AirlockRequestResult.accepted();
    }

    /**
     * P3: reserve this tick's pump watts for the locks that are actually going to move gas.
     *
     * <p>The ADR-0016 D7 transient idiom, for the third time in this package: a parked lock is not
     * a load and does not churn generation. A lock that stalled unpowered last tick keeps asking,
     * which is what lets it resume the moment a breaker closes.
     *
     * @param ship the incarnation
     * @param tick the ingesting tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = live(ship);
        if (work == null || tick.equals(work.lastDeclared)) {
            return;
        }
        work.lastDeclared = tick;
        Set<ComponentKey> wanted = new LinkedHashSet<>(work.demand);
        wanted.addAll(work.requests.keySet());
        int reserved = 0;
        for (ComponentKey controller : wanted) {
            if (reserved >= tuning.maximumAirlocksPerShip()) {
                break;
            }
            ComponentResult<ComponentRecord> found = components.get(controller, ship.ship());
            if (!found.isAvailable() || unavailable(found.orElseThrow().operatingState())) {
                continue;
            }
            reserved++;
            allocation.reserveTransient(ship, controller, tuning.pumpWatts());
        }
    }

    /**
     * P6: advance every cycling lock by one tick.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the view, empty only when the ship is not live to this system
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public Optional<AirlockShipView> solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipWork work = live(ship);
        if (work == null) {
            return Optional.empty();
        }
        // A second solve in one tick would advance every clock twice from one allocation, so it
        // returns what the first one decided. The same rule the gas solve already follows.
        if (tick.equals(work.lastSolved) && work.last != null) {
            return Optional.of(work.last);
        }
        work.lastSolved = tick;
        work.staged.clear();
        List<ComponentRecord> controllers = controllers(ship.ship());
        CompartmentPublishedView view = topology.published(ship.ship()).orElse(null);
        long version = view == null ? 0L : view.topologyVersion();
        if (controllers.isEmpty()) {
            work.requests.clear();
            work.demand.clear();
            work.last = AirlockShipView.empty(ship.ship(), version);
            return Optional.of(work.last);
        }
        boolean topologyUsable = view != null && !view.dirty() && view.ownershipValid();
        if (topologyUsable
                && work.lastTopologyVersion >= 0L
                && view.topologyVersion() < work.lastTopologyVersion) {
            // A view that went backwards is a view this system has already driven doors against.
            // Its neighbour degrades on exactly this and the airlock has more to lose by not:
            // a stale aperture state would let a cycle believe a door it opened is still shut.
            topologyUsable = false;
        }
        AtmosphereShipView gas = atmosphere.last(ship.ship()).orElse(null);
        boolean gasUsable = topologyUsable
                && gas != null
                && gas.solvable()
                && gas.topologyVersion() == view.topologyVersion();
        if (topologyUsable) {
            work.lastTopologyVersion = view.topologyVersion();
        }

        // One pass over the ship's apertures per solve, shared by every lock advanced this tick,
        // rather than one per lock. The index is built only when a lock actually needs a layout.
        Map<CompartmentId, List<CompartmentConnection>> doorIndex =
                topologyUsable ? null : Map.of();

        List<AirlockStatus> statuses = new ArrayList<>();
        LinkedHashSet<ComponentKey> nextDemand = new LinkedHashSet<>();
        double pumped = 0.0;
        boolean exhausted = false;
        int advanced = 0;
        // A parked lock costs a row and nothing else, so it must not spend the budget a cycling one
        // needs. The budget counts work; the cursor rotates over the locks that have some, so a
        // seventeenth cycling lock waits a tick rather than waiting forever.
        List<ComponentRecord> active = new ArrayList<>();
        for (ComponentRecord controller : controllers) {
            if (isParked(work, controller)) {
                statuses.add(parkedRow(controller));
            } else {
                active.add(controller);
            }
        }
        int budget = tuning.maximumAirlocksPerShip();
        int start = active.isEmpty() ? 0 : Math.floorMod(work.cursor, active.size());
        for (int offset = 0; offset < active.size(); offset++) {
            ComponentRecord controller = active.get((start + offset) % active.size());
            if (advanced >= budget) {
                exhausted = true;
                statuses.add(deferredRow(controller));
                continue;
            }
            advanced++;
            if (doorIndex == null) {
                doorIndex = AirlockLayout.doorsByCompartment(view);
            }
            AirlockStatus status = advance(
                    ship, tick, work, controller, view, doorIndex, topologyUsable, gasUsable,
                    nextDemand);
            statuses.add(status);
            pumped += status.pumpedMoles();
        }
        work.cursor = active.isEmpty() ? 0 : Math.floorMod(start + advanced, active.size());
        work.requests.clear();
        work.demand.clear();
        work.demand.addAll(nextDemand);
        if (!exhausted) {
            // Cleared only once every lock that had work got it. A controller the budget skipped
            // has not been recovered, and a persisted UNLOCKED that nobody re-derived is a door
            // held open by a timer nobody is running.
            work.recovering = false;
        }
        statuses.sort((left, right) ->
                Long.compare(left.controller().value(), right.controller().value()));
        work.last = new AirlockShipView(ship.ship(), version, statuses, pumped, exhausted);
        return Optional.of(work.last);
    }

    /** Whether this controller has nothing to do: parked, with no request waiting for it. */
    private static boolean isParked(ShipWork work, ComponentRecord controller) {
        return !work.requests.containsKey(controller.key())
                && ((AirlockExtension) controller.extension().orElseThrow()).phase()
                        == AirlockPhase.IDLE;
    }

    private static AirlockStatus parkedRow(ComponentRecord controller) {
        return row(controller, (AirlockExtension) controller.extension().orElseThrow(),
                AirlockStall.NONE);
    }

    private static AirlockStatus deferredRow(ComponentRecord controller) {
        return row(controller, (AirlockExtension) controller.extension().orElseThrow(),
                AirlockStall.BUDGET_DEFERRED);
    }

    private static AirlockStatus row(
            ComponentRecord controller, AirlockExtension extension, AirlockStall stall) {
        return new AirlockStatus(
                controller.key(),
                controller.placement().cell(),
                extension.phase(),
                extension.target(),
                stall,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                0.0,
                0.0,
                0.0,
                0,
                0,
                extension.ticksInPhase(),
                PressureInterlock.notEvaluated());
    }

    /**
     * P8: commit this tick's phase changes through the revision-fenced registry path.
     *
     * @param ship the incarnation
     * @param tick the committing tick
     * @return how many controllers were written
     */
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
        for (Map.Entry<ComponentKey, StagedAirlock> entry : List.copyOf(work.staged.entrySet())) {
            if (write(ship, entry.getKey(), entry.getValue(), tick)) {
                committed++;
            } else {
                failed.add(entry.getKey());
            }
        }
        work.staged.clear();
        if (!failed.isEmpty()) {
            republishConflicts(work, failed, ship.ship());
        }
        return committed;
    }

    /**
     * Write one staged phase, retrying once against a freshly read revision.
     *
     * <p>The retry is not "forcing it over whoever won the race". Nothing but this system writes an
     * {@link AirlockExtension}, so the race is only ever over the record's health and operating
     * state — which the retry re-reads rather than re-asserting from the P6 snapshot. Without it a
     * controller taking damage on successive ticks never commits at all, and because the
     * {@code UNLOCKED} hold clock advances only through this write, the door it is holding open
     * never closes. That is precisely the firefight the lock is supposed to shut for.
     */
    private boolean write(
            ShipHandle ship, ComponentKey controller, StagedAirlock staged, TickStamp tick) {
        if (components.update(
                        controller,
                        ship.ship(),
                        staged.expectedRevision(),
                        staged.health(),
                        staged.operatingState(),
                        Optional.of(staged.next()),
                        ComponentCause.EXPLICIT_MUTATION,
                        tick)
                .isAvailable()) {
            return true;
        }
        ComponentResult<ComponentRecord> fresh = components.get(controller, ship.ship());
        if (!fresh.isAvailable()) {
            return false;
        }
        ComponentRecord current = fresh.orElseThrow();
        return components.update(
                        controller,
                        ship.ship(),
                        current.revision(),
                        current.health(),
                        current.operatingState(),
                        Optional.of(staged.next()),
                        ComponentCause.EXPLICIT_MUTATION,
                        tick)
                .isAvailable();
    }

    /**
     * Correct the published rows for controllers whose write did not land.
     *
     * <p>{@code solve} publishes the phase it decided, because that is what the tick's other
     * readers need; a write refused after it would otherwise leave a row claiming a lock is sealed
     * while the registry says it is still resealing with a door open. The same correction
     * {@code DecompressionSystem} makes for a door, for the same reason.
     */
    private void republishConflicts(ShipWork work, Set<ComponentKey> failed, ShipKey ship) {
        if (work.last == null) {
            return;
        }
        List<AirlockStatus> corrected = new ArrayList<>(work.last.airlocks().size());
        for (AirlockStatus status : work.last.airlocks()) {
            if (!failed.contains(status.controller())) {
                corrected.add(status);
                continue;
            }
            ComponentResult<ComponentRecord> fresh = components.get(status.controller(), ship);
            if (!fresh.isAvailable() || fresh.orElseThrow().extension().isEmpty()) {
                continue;
            }
            AirlockExtension held = (AirlockExtension) fresh.orElseThrow().extension().orElseThrow();
            corrected.add(new AirlockStatus(
                    status.controller(),
                    status.cell(),
                    held.phase(),
                    held.target(),
                    AirlockStall.COMMIT_CONFLICT,
                    status.lock(),
                    status.interior(),
                    status.interiorDoor(),
                    status.exteriorDoor(),
                    status.lockPressurePascals(),
                    status.interiorPressurePascals(),
                    status.pumpedMoles(),
                    status.demandWatts(),
                    status.servedWatts(),
                    held.ticksInPhase(),
                    status.interlock()));
        }
        work.last = new AirlockShipView(
                ship,
                work.last.topologyVersion(),
                corrected,
                work.last.pumpedMoles(),
                work.last.exhausted());
    }

    /**
     * The most recent solve for a ship.
     *
     * @param ship the ship
     * @return empty when no airlock has ever been solved on this ship this process
     */
    public Optional<AirlockShipView> last(ShipKey ship) {
        ShipWork work = ships.get(Objects.requireNonNull(ship, "ship"));
        return work == null ? Optional.empty() : Optional.ofNullable(work.last);
    }

    /**
     * Resolve one controller's lock on demand, for a diagnostic that wants it while parked.
     *
     * <p>Bounded and read-only. The solve deliberately does not do this for a parked lock, because
     * a ship full of idle airlocks must not pay for topology it is not using; a developer typing an
     * inspect command is a different budget.
     *
     * @param ship the ship
     * @param controller the controller component
     * @return the layout, or empty when the controller or the topology is unavailable
     */
    public Optional<AirlockLayout> layoutOf(ShipKey ship, ComponentKey controller) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(controller, "controller");
        CompartmentPublishedView view = topology.published(ship).orElse(null);
        if (view == null) {
            return Optional.empty();
        }
        ComponentResult<ComponentRecord> found = components.get(controller, ship);
        if (!found.isAvailable()
                || !AtmosphereTypes.AIRLOCK_CONTROLLER.equals(found.orElseThrow().typeId())) {
            return Optional.empty();
        }
        return Optional.of(AirlockLayout.resolve(
                view,
                found.orElseThrow().placement().cell(),
                tuning.maximumDoorCellsPerAperture()));
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ships.remove(ship);
            return;
        }
        // A ship this process has never seen is a ship whose components have just come off disk,
        // which is the restart case exactly: whatever phase the extensions carry has to be
        // re-derived rather than resumed as if the process had been running all along.
        boolean firstSighting = !ships.containsKey(ship);
        ShipWork work = ships.computeIfAbsent(ship, ignored -> new ShipWork());
        work.handle = transition.after();
        work.lifecycle = transition.to();
        if (firstSighting) {
            work.recovering = true;
        }
        if (transition.runsLifecycleFence()) {
            work.requests.clear();
            work.staged.clear();
            work.demand.clear();
            work.lastDeclared = null;
            work.lastSolved = null;
            work.last = null;
            work.cursor = 0;
            work.lastTopologyVersion = -1L;
            work.recovering = true;
        }
    }

    // ---------------------------------------------------------------- the cycle

    private AirlockStatus advance(
            ShipHandle ship,
            TickStamp tick,
            ShipWork work,
            ComponentRecord controller,
            CompartmentPublishedView view,
            Map<CompartmentId, List<CompartmentConnection>> doorIndex,
            boolean topologyUsable,
            boolean gasUsable,
            Set<ComponentKey> nextDemand) {
        AirlockExtension before = (AirlockExtension) controller.extension().orElseThrow();
        AirlockExtension next = before;
        if (work.recovering && next.phase() == AirlockPhase.UNLOCKED) {
            // A restart never leaves a door held open on a timer nobody is watching. The hold is
            // the one phase whose whole meaning is "a person is walking through right now", and
            // after a reload there is no such person to be sure of.
            next = next.inPhase(AirlockPhase.RESEALING);
        }
        AirlockSide requested = work.requests.get(controller.key());
        if (requested != null) {
            next = accept(next, requested);
        }
        if (unavailable(controller.operatingState())) {
            return stage(work, controller, before, next, AirlockStall.DAMAGED,
                    AirlockLayout.unresolved(), 0.0, 0.0, 0.0, 0, 0, PressureInterlock.notEvaluated());
        }
        if (next.phase() == AirlockPhase.IDLE) {
            return stage(work, controller, before, next, AirlockStall.NONE,
                    AirlockLayout.unresolved(), 0.0, 0.0, 0.0, 0, 0, PressureInterlock.notEvaluated());
        }
        if (!topologyUsable) {
            return stage(work, controller, before, next, AirlockStall.NO_TOPOLOGY,
                    AirlockLayout.unresolved(), 0.0, 0.0, 0.0, 0, 0, PressureInterlock.notEvaluated());
        }
        if (!gasUsable) {
            return stage(work, controller, before, next, AirlockStall.ATMOSPHERE_UNAVAILABLE,
                    AirlockLayout.unresolved(), 0.0, 0.0, 0.0, 0, 0, PressureInterlock.notEvaluated());
        }
        AirlockLayout layout = AirlockLayout.resolve(
                view, controller.placement().cell(), tuning.maximumDoorCellsPerAperture(),
                doorIndex);
        if (!layout.resolved()) {
            // A clean topology that says this is not a lock is not a transient: the room was
            // rebuilt, or blown open, under a running cycle. The cycle is abandoned rather than
            // frozen, so the controller stops claiming to be mid-cycle and the doors belong to the
            // crew and the automatic bulkhead policy again.
            return stage(work, controller, before, next.inPhase(AirlockPhase.IDLE), layout.stall(),
                    layout, 0.0, 0.0, 0.0, 0, 0, PressureInterlock.notEvaluated());
        }
        CompartmentId lock = layout.lock().orElseThrow();
        CompartmentId interior = layout.interior().orElseThrow();
        CompartmentConnection targetDoor = next.target() == AirlockSide.EXTERIOR
                ? layout.exteriorDoor().orElseThrow()
                : layout.interiorDoor().orElseThrow();
        CompartmentConnection otherDoor = next.target() == AirlockSide.EXTERIOR
                ? layout.interiorDoor().orElseThrow()
                : layout.exteriorDoor().orElseThrow();
        double lockPressure = pressureOf(ship.ship(), lock);
        double interiorPressure = pressureOf(ship.ship(), interior);
        double exteriorPressure = exteriorAir.pressurePascals(ship);
        // Open air outside the exterior door: the lock is brought to a pressure that door may open
        // across, not pumped to vacuum, and a lock already there opens with no cycle at all.
        boolean openAir = exteriorPressure > 0.0
                && next.target() == AirlockSide.EXTERIOR
                && targetDoor.vacuum();
        PressureInterlock interlock = DoorInterlock.evaluate(
                targetDoor,
                endpoint -> pressureOf(ship.ship(), endpoint),
                exteriorPressure,
                interlockThresholdPascals,
                false);
        // The reseal repressurises toward the ship, so it is judged on the inner door whichever
        // side the cycle was working toward.
        PressureInterlock interiorInterlock = targetDoor.equals(layout.interiorDoor().orElseThrow())
                ? interlock
                : DoorInterlock.evaluate(
                        layout.interiorDoor().orElseThrow(),
                        endpoint -> pressureOf(ship.ship(), endpoint),
                        interlockThresholdPascals,
                        false);

        AirlockStall stall = AirlockStall.NONE;
        double pumped = 0.0;
        int demand = 0;
        int served = 0;
        switch (next.phase()) {
            case EQUALISING -> {
                // Every equalising tick is a load, not only the ones that reach the pump. The
                // reservation is made in P3 from what the last solve asked for, so a tick that
                // closes the far door or waits for a motor without asking would leave the next
                // one unreserved — and the cycle would report UNPOWERED for a tick on a ship whose
                // reactor is fine.
                nextDemand.add(controller.key());
                if (otherDoor.open()) {
                    // A lock with both doors open is not a lock. The far one closes first, and
                    // nothing is pumped into a room that is currently joined to the other side.
                    if (!commandAperture(ship, tick, otherDoor, false)
                            || refusedLastTick(ship.ship(), otherDoor)) {
                        stall = AirlockStall.DOOR_REFUSED;
                    }
                    next = next.ticked();
                } else if (targetDoor.open()) {
                    next = next.inPhase(AirlockPhase.UNLOCKED);
                } else if (equalised(next.target(), openAir, lockPressure, interlock)
                        && interlock.permitsOpening()) {
                    if (!commandAperture(ship, tick, targetDoor, true)
                            || refusedLastTick(ship.ship(), targetDoor)) {
                        stall = AirlockStall.DOOR_REFUSED;
                    }
                    next = next.ticked();
                } else {
                    demand = tuning.pumpWatts();
                    served = servedWatts(ship.ship(), controller.key(), demand);
                    if (served < demand) {
                        stall = AirlockStall.UNPOWERED;
                    } else {
                        Pumped result = openAir
                                ? pumpToAmbient(ship, view, lock, interior, lockPressure,
                                        interiorPressure, exteriorPressure)
                                : pump(ship, view, next.target(), lock, interior,
                                        lockPressure, interiorPressure);
                        pumped = result.moles();
                        stall = result.stall();
                    }
                    next = next.ticked();
                }
            }
            case UNLOCKED -> {
                if (!targetDoor.open()) {
                    next = next.inPhase(AirlockPhase.RESEALING);
                } else {
                    next = next.ticked();
                    if (next.ticksInPhase() >= tuning.unlockedHoldTicks()) {
                        next = next.inPhase(AirlockPhase.RESEALING);
                    }
                }
            }
            case RESEALING -> {
                if (targetDoor.open() || otherDoor.open()) {
                    boolean commanded = true;
                    if (targetDoor.open()) {
                        commanded &= commandAperture(ship, tick, targetDoor, false);
                    }
                    if (otherDoor.open()) {
                        commanded &= commandAperture(ship, tick, otherDoor, false);
                    }
                    if (!commanded
                            || refusedLastTick(ship.ship(), targetDoor)
                            || refusedLastTick(ship.ship(), otherDoor)) {
                        stall = AirlockStall.DOOR_REFUSED;
                    }
                    next = next.ticked();
                } else if (interiorInterlock.permitsOpening()) {
                    next = next.inPhase(AirlockPhase.IDLE);
                } else {
                    // A lock parks at the ship's own pressure, not at whatever the last cycle left
                    // in it. That is not tidiness: an evacuated lock's outer door has almost no
                    // differential across it, so the interlock would permit anyone to open the hull
                    // — and from inside the lock, an inward cycle is the second half of walking a
                    // stranger aboard. Independent review found exactly that path. Repressurising
                    // before the lock is called sealed puts a full atmosphere back behind the outer
                    // door, where the interlock is what refuses it again.
                    nextDemand.add(controller.key());
                    demand = tuning.pumpWatts();
                    served = servedWatts(ship.ship(), controller.key(), demand);
                    if (served < demand) {
                        stall = AirlockStall.UNPOWERED;
                    } else {
                        Pumped result = pump(
                                ship, view, AirlockSide.INTERIOR, lock, interior,
                                lockPressure, interiorPressure);
                        pumped = result.moles();
                        stall = result.stall();
                    }
                    next = next.ticked();
                }
            }
            default -> {
                // IDLE is answered above; the switch is exhaustive over the enum regardless.
            }
        }
        return stage(
                work, controller, before, next, stall, layout,
                lockPressure, interiorPressure, pumped, demand, served, interlock);
    }

    /** Whether the lock has reached the pressure this cycle was aiming at. */
    private boolean equalised(
            AirlockSide target, boolean openAir, double lockPressure, PressureInterlock interlock) {
        if (openAir) {
            return interlock.permitsOpening();
        }
        return target == AirlockSide.EXTERIOR
                ? lockPressure <= tuning.evacuatedPressurePascals()
                : interlock.permitsOpening();
    }

    /**
     * Move one tick's worth of gas between the lock and the compartment beside it.
     *
     * <p>Toward vacuum the lock is pumped <em>into</em> the ship rather than vented to space, which
     * is what makes a cycle cost the ship almost nothing: what is thrown away is the
     * {@code evacuatedPressurePascals} still left in the lock when the door opens, and that loss
     * appears in the ordinary ADR-0034 vacuum-loss term where an engineer can see it.
     */
    private Pumped pump(
            ShipHandle ship,
            CompartmentPublishedView view,
            AirlockSide target,
            CompartmentId lock,
            CompartmentId interior,
            double lockPressure,
            double interiorPressure) {
        double molarPressure = atmosphere.tuning().molarPressurePerCubicMetre();
        int lockVolume = volumeOf(view, lock);
        int interiorVolume = volumeOf(view, interior);
        if (lockVolume <= 0 || interiorVolume <= 0 || molarPressure <= 0.0) {
            return new Pumped(0.0, AirlockStall.ATMOSPHERE_UNAVAILABLE);
        }
        if (target == AirlockSide.EXTERIOR) {
            double want = moles(lockPressure - tuning.evacuatedPressurePascals(),
                    lockVolume, molarPressure);
            double move = Math.min(tuning.pumpMolesPerTick(), want);
            return move <= 0.0
                    ? new Pumped(0.0, AirlockStall.NONE)
                    : new Pumped(
                            atmosphere.transfer(ship, lock, interior, move), AirlockStall.NONE);
        }
        // Both sides move, so the amount that closes the gap is not "fill the lock to the
        // neighbour's current pressure". Filling to a moving target overshoots: the lock comes up
        // while the compartment it is drawing from goes down, they cross, and a cycle that aimed at
        // the old number stalls one pascal past its own goal with nothing left to pump. Solving for
        // the amount at which the two sides are exactly the threshold apart is what makes the
        // equalisation converge in one step and stop there.
        double gap = Math.abs(interiorPressure - lockPressure) - interlockThresholdPascals;
        if (gap <= 0.0) {
            return new Pumped(0.0, AirlockStall.NONE);
        }
        double want = gap / (molarPressure * (1.0 / interiorVolume + 1.0 / lockVolume));
        double move = Math.min(tuning.pumpMolesPerTick(), want);
        if (lockPressure > interiorPressure) {
            // An over-pressurised lock is pushed back into the ship rather than left to stall:
            // the pump runs both ways, and the gas is the ship's either way.
            return move <= 0.0
                    ? new Pumped(0.0, AirlockStall.NONE)
                    : new Pumped(
                            atmosphere.transfer(ship, lock, interior, move), AirlockStall.NONE);
        }
        return drawFromInterior(ship, lock, interior, move, interiorPressure, interiorVolume,
                molarPressure);
    }

    /**
     * Bring the lock to the open air outside its exterior door, using the ship's air.
     *
     * <p>The lock is judged against the outside, not against the ship, so it is filled (or relieved)
     * toward the ambient pressure rather than toward the interior's. Only used when the exterior
     * is open air; in vacuum the lock is pumped down instead.
     */
    private Pumped pumpToAmbient(
            ShipHandle ship,
            CompartmentPublishedView view,
            CompartmentId lock,
            CompartmentId interior,
            double lockPressure,
            double interiorPressure,
            double ambientPressure) {
        double molarPressure = atmosphere.tuning().molarPressurePerCubicMetre();
        int lockVolume = volumeOf(view, lock);
        int interiorVolume = volumeOf(view, interior);
        if (lockVolume <= 0 || interiorVolume <= 0 || molarPressure <= 0.0) {
            return new Pumped(0.0, AirlockStall.ATMOSPHERE_UNAVAILABLE);
        }
        if (lockPressure > ambientPressure) {
            double move = Math.min(
                    tuning.pumpMolesPerTick(),
                    moles(lockPressure - ambientPressure, lockVolume, molarPressure));
            return move <= 0.0
                    ? new Pumped(0.0, AirlockStall.NONE)
                    : new Pumped(
                            atmosphere.transfer(ship, lock, interior, move), AirlockStall.NONE);
        }
        double move = Math.min(
                tuning.pumpMolesPerTick(),
                moles(ambientPressure - lockPressure, lockVolume, molarPressure));
        return drawFromInterior(ship, lock, interior, move, interiorPressure, interiorVolume,
                molarPressure);
    }

    /** Move gas from the ship into the lock, never below the interior's reserve. */
    private Pumped drawFromInterior(
            ShipHandle ship,
            CompartmentId lock,
            CompartmentId interior,
            double wanted,
            double interiorPressure,
            int interiorVolume,
            double molarPressure) {
        double move = wanted;
        double spare = moles(
                interiorPressure - tuning.minimumInteriorPressurePascals(),
                interiorVolume,
                molarPressure);
        if (spare <= 0.0) {
            return new Pumped(0.0, AirlockStall.NO_RESERVE);
        }
        AirlockStall stall = AirlockStall.NONE;
        if (move > spare) {
            move = spare;
            stall = AirlockStall.NO_RESERVE;
        }
        return move <= 0.0
                ? new Pumped(0.0, stall)
                : new Pumped(atmosphere.transfer(ship, interior, lock, move), stall);
    }

    /** Ask every door component of one aperture for a position, and say whether all were taken. */
    private boolean commandAperture(
            ShipHandle ship, TickStamp tick, CompartmentConnection aperture, boolean open) {
        // No second budget here: AirlockLayout already refused any aperture wider than
        // maximumDoorCellsPerAperture, so the loop is bounded by that one number at the only place
        // it is decided. A cap repeated here would read as an independent limit that can disagree.
        boolean accepted = true;
        for (BlockCell cell : aperture.cells()) {
            ComponentRecord door = doorAt(ship.ship(), cell);
            if (door == null) {
                continue;
            }
            DoorExtension extension = (DoorExtension) door.extension().orElseThrow();
            if (extension.open() == open) {
                continue;
            }
            DoorRequestResult result = doors.requestDoor(
                    ship,
                    door.key(),
                    open ? DoorControlCommand.OPEN : DoorControlCommand.CLOSE,
                    tick);
            if (!result.isAccepted()) {
                accepted = false;
            }
        }
        return accepted;
    }

    /**
     * Whether the door system refused this aperture the last time it decided it.
     *
     * <p>{@link DoorCommandPort} answers whether the P3 intake took the request; whether the door
     * moved is decided a tick later against power, damage and obstruction. Without reading that
     * back, a cycle waiting on a destroyed door reports {@code NONE} forever — advancing, it says,
     * while one door of the lock stands open. The three reasons
     * {@link AirlockStall#DOOR_REFUSED} names are all on this side of the boundary.
     */
    private boolean refusedLastTick(ShipKey ship, CompartmentConnection aperture) {
        for (BlockCell cell : aperture.cells()) {
            BulkheadOutcome outcome = doorOutcomes.lastDoorOutcome(ship, cell).orElse(null);
            if (outcome == BulkheadOutcome.OBSTRUCTED
                    || outcome == BulkheadOutcome.UNPOWERED
                    || outcome == BulkheadOutcome.DAMAGED
                    || outcome == BulkheadOutcome.COMMIT_CONFLICT
                    || outcome == BulkheadOutcome.PRESSURE_INTERLOCK) {
                return true;
            }
        }
        return false;
    }

    private AirlockStatus stage(
            ShipWork work,
            ComponentRecord controller,
            AirlockExtension before,
            AirlockExtension next,
            AirlockStall stall,
            AirlockLayout layout,
            double lockPressure,
            double interiorPressure,
            double pumped,
            int demand,
            int served,
            PressureInterlock interlock) {
        if (!next.equals(before)) {
            work.staged.put(
                    controller.key(),
                    new StagedAirlock(
                            next,
                            controller.revision(),
                            controller.health(),
                            controller.operatingState()));
        } else {
            work.staged.remove(controller.key());
        }
        return new AirlockStatus(
                controller.key(),
                controller.placement().cell(),
                next.phase(),
                next.target(),
                stall,
                layout.lock(),
                layout.interior(),
                layout.interiorDoor().map(CompartmentConnection::id),
                layout.exteriorDoor().map(CompartmentConnection::id),
                lockPressure,
                interiorPressure,
                pumped,
                demand,
                served,
                next.ticksInPhase(),
                interlock);
    }

    /**
     * Fold a crew request into the current state.
     *
     * <p>Asking for the side that is already open extends the hold rather than restarting the
     * cycle, which is what a person holding a door for someone behind them actually means.
     */
    private static AirlockExtension accept(AirlockExtension current, AirlockSide requested) {
        if (current.target() == requested) {
            return switch (current.phase()) {
                case UNLOCKED -> current.inPhase(AirlockPhase.UNLOCKED);
                case EQUALISING -> current;
                default -> current.cycling(requested);
            };
        }
        return current.cycling(requested);
    }

    private static double moles(double pressureDelta, int volumeCells, double molarPressure) {
        double amount = pressureDelta * volumeCells / molarPressure;
        return Double.isFinite(amount) && amount > 0.0 ? amount : 0.0;
    }

    private static int volumeOf(CompartmentPublishedView view, CompartmentId compartment) {
        var aggregates = view.compartments().get(compartment);
        return aggregates == null ? 0 : aggregates.volumeCells();
    }

    private double pressureOf(ShipKey ship, CompartmentId compartment) {
        return atmosphere.status(ship, compartment)
                .map(CompartmentAtmosphereStatus::pressurePascals)
                .orElse(0.0);
    }

    private int servedWatts(ShipKey ship, ComponentKey controller, int demand) {
        if (demand == 0) {
            return 0;
        }
        PowerAllocationView view = allocation.last(ship).orElse(null);
        if (view == null) {
            return 0;
        }
        PowerConsumerShare share = view.attached().get(controller);
        return share == null ? 0 : Math.min(demand, share.served());
    }

    private ComponentRecord doorAt(ShipKey ship, BlockCell cell) {
        ComponentResult<List<ComponentRecord>> found =
                components.inRegion(ship, BlockRegion.of(cell));
        if (!found.isAvailable()) {
            return null;
        }
        for (ComponentRecord record : found.orElseThrow()) {
            if (AtmosphereTypes.DOOR.equals(record.typeId())
                    && record.placement().cell().equals(cell)
                    && record.extension().isPresent()) {
                return record;
            }
        }
        return null;
    }

    private List<ComponentRecord> controllers(ShipKey ship) {
        List<ComponentRecord> found = new ArrayList<>(
                components.byCapability(ship, AtmosphereTypes.AIRLOCK_CONTROL));
        found.removeIf(record -> record.extension().isEmpty());
        found.sort((a, b) -> Long.compare(a.key().value(), b.key().value()));
        return found;
    }

    private ShipWork live(ShipHandle ship) {
        ShipWork work = ships.get(ship.ship());
        if (work == null || work.handle == null || work.lifecycle != ShipLifecycleState.ACTIVE) {
            return null;
        }
        return work.handle.epoch().equals(ship.epoch()) ? work : null;
    }

    private static boolean unavailable(ComponentOperatingState state) {
        return state == ComponentOperatingState.INOPERATIVE
                || state == ComponentOperatingState.DESTROYED;
    }

    private record Pumped(double moles, AirlockStall stall) {
    }

    private record StagedAirlock(
            AirlockExtension next,
            ComponentRevision expectedRevision,
            ComponentHealth health,
            ComponentOperatingState operatingState) {
    }

    private static final class ShipWork {
        private ShipHandle handle;
        private ShipLifecycleState lifecycle = ShipLifecycleState.ACTIVE;
        private boolean recovering;
        private TickStamp lastDeclared;
        private TickStamp lastSolved;
        private AirlockShipView last;
        private int cursor;
        private long lastTopologyVersion = -1L;
        private final Map<ComponentKey, AirlockSide> requests = new LinkedHashMap<>();
        private final Map<ComponentKey, StagedAirlock> staged = new LinkedHashMap<>();
        private final LinkedHashSet<ComponentKey> demand = new LinkedHashSet<>();
    }
}
