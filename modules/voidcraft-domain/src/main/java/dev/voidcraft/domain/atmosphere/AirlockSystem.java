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
    private final AirlockTuning tuning;
    private final DecompressionTuning doorPolicy;
    private final Map<ShipKey, ShipWork> ships = new LinkedHashMap<>();

    /**
     * @param components the registry airlock controllers and doors live in
     * @param topology the published compartment view this system reads and never mutates
     * @param atmosphere the gas system the cycle prices rooms from and pumps through
     * @param allocation the P5 solver the pump's watts are reserved against
     * @param doors the one door intake; the cycle asks it exactly as a station does
     * @param tuning the airlock policy
     * @param doorPolicy the door policy, for the interlock rating the cycle equalises to
     */
    public AirlockSystem(
            ComponentRegistry components,
            CompartmentTopologySource topology,
            CompartmentAtmosphereSystem atmosphere,
            PowerAllocationSystem allocation,
            DoorCommandPort doors,
            AirlockTuning tuning,
            DecompressionTuning doorPolicy) {
        this.components = Objects.requireNonNull(components, "components");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.doors = Objects.requireNonNull(doors, "doors");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.doorPolicy = Objects.requireNonNull(doorPolicy, "doorPolicy");
        if (!tuning.reachesInterlock(doorPolicy.pressureInterlockThresholdPascals())) {
            // A lock that pumped down to more than its own doors are rated for would equalise
            // forever and never open. Refusing the pair here is the only place both numbers meet.
            throw new IllegalArgumentException(
                    "evacuated pressure " + tuning.evacuatedPressurePascals()
                            + " Pa exceeds the interlock rating "
                            + doorPolicy.pressureInterlockThresholdPascals() + " Pa");
        }
    }

    /** The airlock policy this system was built with, for diagnostics that print the table. */
    public AirlockTuning tuning() {
        return tuning;
    }

    /** The door rating the cycle equalises to, in pascals. */
    public double interlockThresholdPascals() {
        return doorPolicy.pressureInterlockThresholdPascals();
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
            work.recovering = false;
            work.last = AirlockShipView.empty(ship.ship(), version);
            return Optional.of(work.last);
        }
        boolean topologyUsable = view != null && !view.dirty() && view.ownershipValid();
        AtmosphereShipView gas = atmosphere.last(ship.ship()).orElse(null);
        boolean gasUsable = topologyUsable
                && gas != null
                && gas.solvable()
                && gas.topologyVersion() == view.topologyVersion();

        List<AirlockStatus> statuses = new ArrayList<>();
        LinkedHashSet<ComponentKey> nextDemand = new LinkedHashSet<>();
        double pumped = 0.0;
        boolean exhausted = false;
        int considered = 0;
        for (ComponentRecord controller : controllers) {
            if (considered >= tuning.maximumAirlocksPerShip()) {
                exhausted = true;
                break;
            }
            considered++;
            AirlockStatus status = advance(
                    ship, tick, work, controller, view, topologyUsable, gasUsable, nextDemand);
            statuses.add(status);
            pumped += status.pumpedMoles();
        }
        work.requests.clear();
        work.demand.clear();
        work.demand.addAll(nextDemand);
        work.recovering = false;
        work.last = new AirlockShipView(ship.ship(), version, statuses, pumped, exhausted);
        return Optional.of(work.last);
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
        for (Map.Entry<ComponentKey, StagedAirlock> entry : List.copyOf(work.staged.entrySet())) {
            StagedAirlock staged = entry.getValue();
            ComponentResult<ComponentRecord> result = components.update(
                    entry.getKey(),
                    ship.ship(),
                    staged.expectedRevision(),
                    staged.health(),
                    staged.operatingState(),
                    Optional.of(staged.next()),
                    ComponentCause.EXPLICIT_MUTATION,
                    tick);
            if (result.isAvailable()) {
                committed++;
            }
            // A refused write is a lost tick and nothing worse: the phase is re-derived next tick
            // from whatever the registry actually holds, which is the state the rest of the ship
            // agrees with. Forcing it would be writing over whoever won the race.
        }
        work.staged.clear();
        return committed;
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
                view, controller.placement().cell(), tuning.maximumDoorCellsPerAperture());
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
        PressureInterlock interlock = DoorInterlock.evaluate(
                targetDoor,
                endpoint -> pressureOf(ship.ship(), endpoint),
                doorPolicy.pressureInterlockThresholdPascals(),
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
                    if (!commandAperture(ship, tick, otherDoor, false)) {
                        stall = AirlockStall.DOOR_REFUSED;
                    }
                    next = next.ticked();
                } else if (targetDoor.open()) {
                    next = next.inPhase(AirlockPhase.UNLOCKED);
                } else if (equalised(next.target(), lockPressure, interlock)
                        && interlock.permitsOpening()) {
                    if (!commandAperture(ship, tick, targetDoor, true)) {
                        stall = AirlockStall.DOOR_REFUSED;
                    }
                    next = next.ticked();
                } else {
                    demand = tuning.pumpWatts();
                    served = servedWatts(ship.ship(), controller.key(), demand);
                    if (served < demand) {
                        stall = AirlockStall.UNPOWERED;
                    } else {
                        Pumped result = pump(
                                ship, view, next.target(), lock, interior,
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
                if (!targetDoor.open() && !otherDoor.open()) {
                    next = next.inPhase(AirlockPhase.IDLE);
                } else {
                    boolean commanded = true;
                    if (targetDoor.open()) {
                        commanded &= commandAperture(ship, tick, targetDoor, false);
                    }
                    if (otherDoor.open()) {
                        commanded &= commandAperture(ship, tick, otherDoor, false);
                    }
                    if (!commanded) {
                        stall = AirlockStall.DOOR_REFUSED;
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
            AirlockSide target, double lockPressure, PressureInterlock interlock) {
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
        double gap = Math.abs(interiorPressure - lockPressure)
                - doorPolicy.pressureInterlockThresholdPascals();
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
        boolean accepted = true;
        int commanded = 0;
        for (BlockCell cell : aperture.cells()) {
            if (commanded >= tuning.maximumDoorCellsPerAperture()) {
                break;
            }
            ComponentRecord door = doorAt(ship.ship(), cell);
            if (door == null) {
                continue;
            }
            DoorExtension extension = (DoorExtension) door.extension().orElseThrow();
            if (extension.open() == open) {
                continue;
            }
            commanded++;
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
        private final Map<ComponentKey, AirlockSide> requests = new LinkedHashMap<>();
        private final Map<ComponentKey, StagedAirlock> staged = new LinkedHashMap<>();
        private final LinkedHashSet<ComponentKey> demand = new LinkedHashSet<>();
    }
}
