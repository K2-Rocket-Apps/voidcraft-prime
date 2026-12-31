package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.match.MatchSideListener;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneBaySnapshot;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneClass;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneFabricationRecipe;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneFleetView;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneNavigationView;
import dev.voidcraft.model.drone.DroneServicingCost;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.drone.DroneWeaponTarget;
import dev.voidcraft.model.drone.RepairPriorityTier;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairMaterialCatalog;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.TreeMap;

/**
 * The server's repair drones (ADR-0178, spec sections 5, 10 to 13): per ship, a bay material locker, bays that charge,
 * service and fabricate, drones with a ship-local pose and a state machine, and one bounded scheduler that hands
 * {@code RepairSystem} tasks to drones.
 *
 * <p><b>Same capabilities as crew.</b> A drone repairs only by starting an ordinary {@code RepairSystem} action as its
 * own actor, admitted by {@link DroneActorRoster} and paid for from its hold by {@link DroneRepairInventory}; it never
 * mutates a block or component itself.
 *
 * <p><b>Bounded.</b> Work per tick scales with fitted ships and their drones (at most
 * {@link DroneFleetSnapshot#MAX_BAYS} each). The scheduler re-ranks a ship's task board only when the board's version
 * changed, a drone freed up, an order arrived, or {@link RepairDroneTuning#evaluateIntervalTicks} passed; path
 * search is {@link DroneNavigator}'s budgeted A*; cargo moves at most
 * {@link RepairDroneTuning#cargoItemsPerTick} items per ship per tick, only on demand from a docked
 * drone, a servicing or a fabrication.
 *
 * <p><b>Fleet Battle.</b> {@link DroneFleetBattleLock} is read every tick and the match registry's listener fires on
 * the tick control is taken: work is interrupted and refunded at once, launches and orders are refused with
 * {@link DroneFaultCode#DRONE_FLEET_BATTLE_DISABLED}, flying drones go home under their own power and never repair.
 *
 * <p><b>Never duplicated.</b> Materials are in exactly one of cargo, locker, hold, escrow, a servicing bill or a
 * fabrication order. A destroyed drone's hold spills into the locker if it was docked and is lost if it was flying.
 */
public final class RepairDroneSystem
        implements DroneCommandPort, MatchSideListener, ShipLifecycleListener, DamageCommitObserver {

    private static final Comparator<BlockTypeId> TYPE_ORDER =
            Comparator.comparing(BlockTypeId::namespace).thenComparing(BlockTypeId::path);
    private static final int MAX_NAVIGATION_WAIT_TICKS = 600;
    private static final int MAX_BAY_WAIT_TICKS = 600;
    private static final int MAX_CARGO_WAIT_TICKS = 100;
    private static final int NAVIGATION_RETRY_TICKS = 20;
    private static final int MAX_LIMIT_RETRIES = 3;
    private static final int TRAFFIC_YIELD_TICKS = 20;
    /** Flight a drone claims ahead: a crossing it closes to others stays open long enough for one already in it. */
    private static final double CLAIM_REACH = 8;
    /** Pace for a search that found no way round, when only the hull itself could have changed. */
    private static final int ROUND_RETRY_TICKS = 100;

    private final RepairDroneTuning tuning;
    private final DroneRepairBoard board;
    private final DroneTaskTiers tiers;
    private final DroneNavigator navigator;
    private final DronePowerPort power;
    private final ShipCargoPort cargo;
    private final DroneThreatPort threat;
    private final DroneBayDoorPort doors;
    private final DroneFleetBattleLock lock;
    private final Map<ShipKey, Fleet> fleets = new LinkedHashMap<>();
    private final Map<DroneId, Drone> drones = new HashMap<>();
    private final Map<ShipKey, ShipHandle> handles = new HashMap<>();
    private final Set<ShipKey> unreadableSaves = new LinkedHashSet<>();
    private boolean savesListed = true;
    private BiPredicate<ShipKey, UUID> friendlyShooter = (ship, player) -> true;
    private ProtectionPolicy directHitProtection = ProtectionPolicy.denyAll("PROTECTION_UNCONFIGURED");
    private final Set<ShipKey> retired = new LinkedHashSet<>();
    private TickStamp lastTick = new TickStamp(0);
    private long launches;
    private long repairsCompleted;
    private long destroyedCount;
    private long fabricatedCount;
    private long itemsResupplied;
    private long itemsLost;

    public RepairDroneSystem(
            RepairDroneTuning tuning,
            DroneRepairBoard board,
            DroneTaskTiers tiers,
            DroneNavigator navigator,
            DronePowerPort power,
            ShipCargoPort cargo,
            DroneThreatPort threat,
            DroneBayDoorPort doors,
            DroneFleetBattleLock lock) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.board = Objects.requireNonNull(board, "board");
        this.tiers = Objects.requireNonNull(tiers, "tiers");
        this.navigator = Objects.requireNonNull(navigator, "navigator");
        this.power = Objects.requireNonNull(power, "power");
        this.cargo = Objects.requireNonNull(cargo, "cargo");
        this.threat = Objects.requireNonNull(threat, "threat");
        this.doors = Objects.requireNonNull(doors, "doors");
        this.lock = Objects.requireNonNull(lock, "lock");
    }

    // -----------------------------------------------------------------
    // fitting
    // -----------------------------------------------------------------

    /** Prevents a fresh fit from replacing a saved fleet whose contents the server could not read. */
    public void unreadableSave(ShipKey ship) {
        unreadableSaves.add(ship);
    }

    /** If the fleet directory could not be listed, a new ship cannot prove it has no prior fit. */
    public void unreadableSaveDirectory() {
        savesListed = false;
    }

    public boolean fitHistoryAvailable(ShipKey ship) {
        return savesListed && !unreadableSaves.contains(ship);
    }

    /**
     * Fits a ship with bays and an empty locker (Stage 5 calls this once per hull, on first spawn).
     *
     * @param ship the carrier, active now
     * @param sites her bays, in slot order
     * @param lockerCapacity the most items her locker takes in from cargo
     */
    public void fit(ShipHandle ship, List<DroneBaySite> sites, int lockerCapacity) {
        Objects.requireNonNull(ship, "ship");
        if (!fitHistoryAvailable(ship.ship())) {
            throw new IllegalStateException("Cannot commission over unreadable fleet data for " + ship.ship());
        }
        if (fleets.containsKey(ship.ship())) {
            throw new IllegalStateException(ship.ship() + " is already fitted");
        }
        if (sites.isEmpty() || sites.size() > DroneFleetSnapshot.MAX_BAYS || lockerCapacity < 0) {
            throw new IllegalArgumentException("a fit needs 1.." + DroneFleetSnapshot.MAX_BAYS + " bays");
        }
        Fleet fleet = new Fleet(ship.ship(), lockerCapacity);
        for (DroneBaySite site : sites) {
            if (fleet.bays.put(site.id(), new Bay(site, fleet.bays.size() + 1)) != null) {
                throw new IllegalArgumentException("duplicate bay " + site.id());
            }
        }
        fleet.handle = ship;
        handles.put(ship.ship(), ship);
        fleets.put(ship.ship(), fleet);
        retired.remove(ship.ship());
    }

    /** After a damaged feed is rebuilt, bind the newly discovered key at its fitted cell. */
    public void watchBayFeeds(dev.voidcraft.domain.component.ComponentRegistry components,
            dev.voidcraft.domain.ship.ShipBlockPort blocks) {
        var feedType = new BlockTypeId("voidcraft", "drone_bay_feed");
        components.addCommitListener(event -> {
            if (!(event instanceof dev.voidcraft.model.component.ComponentEvent.Registered added)
                    || !added.record().typeId().equals(dev.voidcraft.domain.power.PowerTypes.CONSUMER)) {
                return;
            }
            Fleet fleet = fleets.get(added.ship());
            if (fleet == null || fleet.handle == null) {
                return;
            }
            BlockCell cell = added.record().placement().cell();
            for (Bay bay : fleet.bays.values()) {
                if (bay.site.feedCell().filter(cell::equals).isPresent() && blocks.sample(fleet.handle, cell)
                        .value().filter(sample -> sample.type().equals(feedType)).isPresent()) {
                    var old = bay.site;
                    bay.site = new DroneBaySite(old.id(), old.largest(), old.dock(), old.mouth(),
                            Optional.of(added.component()), old.design());
                    fleet.dirty = true;
                    fleet.persistDirty = true;
                }
            }
        });
    }

    /** Adds one validated, player-built cradle. Its resources and occupancy both start empty. */
    public Optional<DroneFaultCode> fitEmptyBay(ShipHandle handle, BlockCell dock, ComponentKey consumer,
            ComponentGrade grade) {
        if (!fitHistoryAvailable(handle.ship())) {
            return Optional.of(DroneFaultCode.BAY_DAMAGED);
        }
        if (lock.locked(handle.ship())) {
            return Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED);
        }
        Fleet fleet = fleets.get(handle.ship());
        if (fleet != null) {
            for (Bay bay : fleet.bays.values()) {
                if (Math.abs(bay.site.dock().x() - dock.x()) < 3 && Math.abs(bay.site.dock().z() - dock.z()) < 3
                        && Math.abs(bay.site.dock().y() - dock.y()) < 6) {
                    return Optional.of(DroneFaultCode.BAY_BUSY);
                }
            }
            if (fleet.bays.size() >= DroneFleetSnapshot.MAX_BAYS) {
                return Optional.of(DroneFaultCode.BAY_BUSY);
            }
        }
        long nextId = fleet == null ? 1 : fleet.bays.keySet().stream().mapToLong(DroneBayId::value).max()
                .orElseThrow() + 1;
        var design = grade == ComponentGrade.CAPITAL ? dev.voidcraft.model.drone.DroneBayDesign.ENDEAVOUR_CAPITAL
                : dev.voidcraft.model.drone.DroneBayDesign.ENDEAVOUR;
        DroneBaySite site = new DroneBaySite(new DroneBayId(nextId), grade, dock, dock.offset(0, 5, 0),
                Optional.of(consumer), design);
        if (fleet == null) {
            fit(handle, List.of(site), 27 * 64);
            fleet = fleetOrThrow(handle.ship());
        } else {
            fleet.bays.put(site.id(), new Bay(site, fleet.bays.size() + 1));
        }
        fleet.dirty = true;
        fleet.persistDirty = true;
        return Optional.empty();
    }

    /**
     * Puts a new drone in an empty bay, or in place of a destroyed one (first-spawn preset drones; fabrication).
     *
     * @param ship the carrier
     * @param bay the bay
     * @param grade the class, at most the bay's largest
     * @param designation the callsign
     * @param charged whether its battery starts full
     * @return the drone
     */
    public DroneId commission(ShipKey ship, DroneBayId bay, ComponentGrade grade, String designation,
            boolean charged) {
        Fleet fleet = fleetOrThrow(ship);
        Bay home = fleet.bays.get(bay);
        if (home == null) {
            throw new IllegalArgumentException("no " + bay + " aboard " + ship);
        }
        if (RepairMaterialCatalog.rank(grade) > RepairMaterialCatalog.rank(home.site.largest())) {
            throw new IllegalArgumentException(bay + " cannot hold a " + grade + " drone");
        }
        DroneId id = DroneId.of(ship, home.slot);
        Drone existing = fleet.drones.get(id);
        if (existing != null && existing.state != DroneState.DESTROYED) {
            throw new IllegalStateException(bay + " already holds a live drone");
        }
        Drone drone = new Drone(id, bay, DroneClass.of(grade), designation, home.site.dockPosition());
        drone.battery = charged ? drone.cls.batteryCapacity() : 0L;
        drone.state = charged ? DroneState.DOCKED_IDLE : DroneState.DOCKED_CHARGING;
        fleet.drones.put(id, drone);
        drones.put(id, drone);
        fleet.dirty = true;
        fleet.persistDirty = true;
        return id;
    }

    /**
     * Stocks the locker (first-spawn supplies). Capacity bounds this as it bounds cargo intake.
     *
     * @return how many it took
     */
    public int stock(ShipKey ship, BlockTypeId type, int count) {
        Fleet fleet = fleetOrThrow(ship);
        if (count < 1) {
            throw new IllegalArgumentException("stock at least one");
        }
        int taken = Math.min(count, fleet.lockerCapacity - fleet.lockerTotal());
        if (taken > 0) {
            fleet.locker.merge(type, taken, Integer::sum);
            fleet.persistDirty = true;
            fleet.dirty = true;
        }
        return Math.max(0, taken);
    }

    /** @return how many of a material the ship's locker holds */
    public int lockerCount(ShipKey ship, BlockTypeId type) {
        Fleet fleet = fleets.get(ship);
        return fleet == null ? 0 : fleet.locker.getOrDefault(type, 0);
    }

    /** @return how many of a material a drone carries in its hold (escrow excluded) */
    public int holdCount(DroneId drone, BlockTypeId type) {
        Drone found = drones.get(drone);
        return found == null ? 0 : found.hold.getOrDefault(type, 0);
    }

    /** @return whether a ship is fitted */
    public boolean fitted(ShipKey ship) {
        return fleets.containsKey(ship);
    }

    // -----------------------------------------------------------------
    // the tick
    // -----------------------------------------------------------------

    /**
     * Advances every active fitted ship's bays, drones, resupply and scheduler. Runs before {@code RepairSystem}'s own
     * advance in the command phase, so a drone that reaches its work starts the action on the same tick.
     */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        lastTick = now;
        for (Fleet fleet : fleets.values()) {
            if (fleet.handle == null) {
                continue;
            }
            boolean locked = lock.locked(fleet.ship);
            if (locked && !fleet.locked) {
                lockdown(fleet);
            } else if (!locked && fleet.locked) {
                fleet.locked = false;
                fleet.dirty = true;
                for (Bay bay : fleet.bays.values()) {
                    bay.fault = null;
                }
            }
            tickBays(fleet, now);
            fleet.movements.clear();
            stabilizeFleet(fleet, now);
            List<Drone> order = List.copyOf(fleet.drones.values());
            // Rotate both motion and dispatch admission; a fixed first bay must not own every tick's work.
            for (int i = 0; i < order.size(); i++) {
                Drone drone = order.get((i + fleet.cursor) % order.size());
                tickDrone(fleet, drone, now);
                if (!drone.pose.equals(drone.stoodAt)) {
                    drone.stoodAt = drone.pose;
                    drone.stoodSince = now.tick();
                }
            }
            resupply(fleet);
            if (!fleet.locked) {
                schedule(fleet, now);
            }
            fleet.cursor = order.isEmpty() ? 0 : (fleet.cursor + 1) % order.size();
        }
    }

    private void tickBays(Fleet fleet, TickStamp now) {
        for (Bay bay : fleet.bays.values()) {
            bay.powered = power.draw(fleet.ship, bay.site, DronePowerPort.STANDBY_WATTS, now);
            Drone occupant = fleet.drones.get(DroneId.of(fleet.ship, bay.slot));
            if (occupant == null || occupant.state != DroneState.PREFLIGHT && occupant.state != DroneState.DOCKING
                    && occupant.state != DroneState.CLAMPED) {
                var pose = occupant == null ? bay.site.dockPosition() : occupant.pose;
                var intent = occupant != null && occupant.state.docked() ? DroneBayDoorPort.Intent.PARK
                        : DroneBayDoorPort.Intent.EMPTY;
                if (occupant != null && occupant.state == DroneState.DISABLED_ADRIFT
                        && DroneBayTravel.inShaft(bay.site, pose)) {
                    intent = DroneBayDoorPort.Intent.HOLD;
                }
                var result = doors.move(fleet.ship, bay.site, intent, pose, now);
                bay.fault = result.fault();
            }
            if (bay.order == null) {
                continue;
            }
            fleet.persistDirty = true;
            if (!power.draw(fleet.ship, bay.site, DronePowerPort.FABRICATOR_WATTS, now)) {
                bay.fault = DroneFaultCode.NO_POWER;
                continue;
            }
            bay.fault = null;
            bay.orderTicks++;
            if (bay.orderTicks >= DroneClass.of(bay.order).fabricationTicks()) {
                ComponentGrade grade = bay.order;
                bay.order = null;
                bay.orderTicks = 0;
                commission(fleet.ship, bay.site.id(), grade, "DRONE-" + bay.slot, false);
                fabricatedCount++;
            }
        }
    }

    private void tickDrone(Fleet fleet, Drone drone, TickStamp now) {
        drone.stateTicks++;
        if (drone.state != DroneState.DOCKED_IDLE && drone.state != DroneState.DESTROYED) {
            fleet.persistDirty = true;
        }
        Bay bay = fleet.bays.get(drone.bay);
        if (drone.state == DroneState.PREFLIGHT) {
            refreshRecoveryEstimate(fleet, bay, drone, now);
        }
        if (drone.carrierBlocked) {
            if (drone.state == DroneState.DISABLED_ADRIFT) {
                return;
            }
            waiting(fleet, drone, drone.carrierUnknown ? DroneNavigationStatus.WAITING_AIRSPACE
                    : DroneNavigationStatus.REPLANNING, now);
            if (drone.state.flying() && !drone.tethered) {
                drain(fleet, bay, drone);
            }
            return;
        }
        if (drone.assignment != null && drone.state != DroneState.REPAIRING
                && !board.retained(fleet.handle, drone.assignment.task, drone.assignment.target)) {
            if (drone.state == DroneState.POWERING_UP || drone.state == DroneState.PREFLIGHT) {
                abortLaunch(fleet, drone);
            } else {
                release(fleet, drone);
                enter(drone, DroneState.RETRACT_TOOLS);
            }
            drone.fault = DroneFaultCode.TASK_UNAVAILABLE;
        }
        if (drone.tethered && drone.state == DroneState.DOCKING
                && !power.draw(fleet.ship, bay.site, DroneServicingCost.WATTS, now)) {
            drone.fault = DroneFaultCode.NO_POWER;
            return;
        }
        switch (drone.state) {
            case DOCKED_IDLE, DOCKED_CHARGING -> charge(fleet, bay, drone, now);
            case SERVICING -> service(fleet, bay, drone, now);
            case CLAMPED -> {
                if (drone.stateTicks >= tuning.clampTicks() + drone.cls.rampTicks() - 6
                        && moveThroughBay(fleet, drone, bay, DroneBayDoorPort.Intent.PARK, now)) {
                    unloadToLocker(fleet, drone);
                    enter(drone, drone.battery < drone.cls.batteryCapacity() ? DroneState.DOCKED_CHARGING
                            : DroneState.DOCKED_IDLE);
                    fleet.dirty = true;
                }
            }
            case POWERING_UP -> {
                if (drone.stateTicks >= tuning.powerUpTicks() + drone.cls.rampTicks() - 6
                        && validateDeparture(fleet, bay, drone, now)) {
                    enter(drone, DroneState.PREFLIGHT);
                }
            }
            case PREFLIGHT -> {
                if (drone.stateTicks >= tuning.preflightTicks()
                        && moveThroughBay(fleet, drone, bay, DroneBayDoorPort.Intent.LAUNCH, now)) {
                    enter(drone, DroneState.TRANSIT);
                }
            }
            case TRANSIT -> transit(fleet, drone, now);
            case SCANNING -> {
                if (!drone.paused && workReady(fleet, drone, now) && drone.stateTicks >= tuning.scanTicks()) {
                    beginRepair(fleet, drone, now);
                }
            }
            case REPAIRING -> {
                if (workReady(fleet, drone, now)) {
                    pollRepair(fleet, drone);
                }
            }
            case VERIFYING -> {
                if (drone.stateTicks >= tuning.scanTicks() / 2) {
                    enter(drone, DroneState.RETRACT_TOOLS);
                }
            }
            case RETRACT_TOOLS -> {
                if (drone.stateTicks >= tuning.retractTicks()) {
                    enter(drone, DroneState.HOLDING);
                    fleet.dirty = true;
                }
            }
            case HOLDING -> {
                if (!drone.paused && drone.assignment == null
                        && (drone.wantsService || drone.holdTotal() == 0
                        || drone.stateTicks >= tuning.holdingTicks())) {
                    goHome(drone, drone.holdTotal() == 0 ? DroneState.RESUPPLY_RETURN : DroneState.RETURN_APPROACH);
                }
            }
            case RESUPPLY_RETURN, RETURN_APPROACH, EMERGENCY_RECALL, DAMAGED -> homeward(fleet, bay, drone, now);
            case DOCKING -> {
                if (moveThroughBay(fleet, drone, bay, DroneBayDoorPort.Intent.RECOVER, now)) {
                    drone.pose = bay.site.dockPosition();
                    enter(drone, DroneState.CLAMPED);
                }
            }
            case RECOVERING -> tow(fleet, bay, drone, now);
            case DISABLED_ADRIFT, DESTROYED -> {
            }
        }
        if (drone.tethered && drone.state.docked()) {
            drone.tethered = false;
            drone.fault = null;
        }
        if (drone.state.flying() && !drone.tethered) {
            drain(fleet, bay, drone);
        }
    }

    private boolean moveThroughBay(Fleet fleet, Drone drone, Bay bay, DroneBayDoorPort.Intent intent, TickStamp now) {
        if (intent == DroneBayDoorPort.Intent.LAUNCH || intent == DroneBayDoorPort.Intent.RECOVER) {
            Drone blocker = bayBlocker(fleet, drone, bay.site);
            if (blocker == null) {
                blocker = trafficBlocker(fleet, drone, intent == DroneBayDoorPort.Intent.LAUNCH
                        ? bay.site.mouthPosition() : bay.site.dockPosition());
            }
            if (blocker != null) {
                requestBayYield(fleet, blocker, drone, now);
                waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
                return false;
            }
        }
        ModelPoint before = drone.pose;
        DroneBayDoorPort.Step step = doors.move(fleet.ship, bay.site, intent, before, now);
        fleet.movements.put(drone.id, new Motion(drone.pose, step.position()));
        drone.pose = step.position();
        if (drone.fault != step.fault()) {
            fleet.dirty = true;
        }
        drone.fault = step.fault();
        if (step.progressed() || !before.equals(step.position())) {
            drone.lastBayProgressTick = now.tick();
            drone.waitStarted = -1;
            drone.trafficWaitStarted = -1;
        }
        if (intent == DroneBayDoorPort.Intent.LAUNCH) {
            if (step.done() || step.progressed() || step.fault() == null || !before.equals(step.position())) {
                drone.bayWaitStarted = -1;
            } else {
                if (drone.bayWaitStarted < 0) {
                    drone.bayWaitStarted = now.tick();
                }
                if (step.fault() == DroneFaultCode.BAY_DAMAGED
                        || now.tick() - drone.bayWaitStarted >= MAX_BAY_WAIT_TICKS) {
                    // This bay cannot own a repair indefinitely while another bay is healthy. Release only
                    // the assignment; abortLaunch reverses an actual lift from its measured position.
                    drone.bayRetryAt = now.tick() + tuning.unreachableCooldownTicks();
                    abortLaunch(fleet, drone);
                    drone.fault = step.fault();
                    return false;
                }
            }
        }
        return step.done();
    }

    /** Resolve the whole fleet against the same carrier frame before any actor reserves its own movement. */
    private void stabilizeFleet(Fleet fleet, TickStamp now) {
        if (fleet.stabilizedTick == now.tick()) {
            return;
        }
        fleet.stabilizedTick = now.tick();
        for (Drone drone : fleet.drones.values()) {
            drone.carrierBlocked = false;
            Bay bay = fleet.bays.get(drone.bay);
            if (!drone.state.away() || drone.tethered || drone.state == DroneState.DOCKING
                    || DroneBayTravel.inShaft(bay.site, drone.pose)) {
                continue;
            }
            var step = navigator.stabilizePose(fleet.ship, drone.pose,
                    DroneAirframeBounds.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now);
            if (step.passage() == DroneAirspace.Passage.OPEN) {
                continue;
            }
            drone.pose = step.position();
            drone.carrierBlocked = true;
            drone.carrierUnknown = step.passage() == DroneAirspace.Passage.UNKNOWN;
            drone.route = null;
            clearTraffic(drone);
            drone.replans++;
            cancelSearch(drone);
            if (drone.action != null && board.resultOf(drone.action)
                    .map(result -> result.status() == RepairStatus.COMPLETED).orElse(false)) {
                pollRepair(fleet, drone);
            }
            if (drone.action != null) {
                RepairActionKey action = drone.action;
                drone.action = null;
                board.interruptActor(drone.id.actor(), RepairFaultCode.INTERRUPTED);
                refundEscrow(action);
            }
            if (drone.assignment != null) {
                enter(drone, DroneState.TRANSIT);
            }
            DroneNavigator.Clearance ownPose = navigator.localSweep(fleet.ship, drone.pose, drone.pose,
                    DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now);
            if (ownPose == DroneNavigator.Clearance.BLOCKED) {
                // A hull can move into the preserved world point. Do not fly an intersecting body through it.
                adrift(fleet, drone);
                drone.navigation = DroneNavigationStatus.START_BLOCKED;
            }
        }
    }

    private void charge(Fleet fleet, Bay bay, Drone drone, TickStamp now) {
        long capacity = drone.cls.batteryCapacity();
        if (drone.battery >= capacity) {
            if (drone.fault == DroneFaultCode.NO_POWER && bay.powered
                    || drone.fault == DroneFaultCode.BATTERY_LOW && drone.state == DroneState.DOCKED_CHARGING) {
                drone.fault = null;
                fleet.dirty = true;
            }
            if (drone.state != DroneState.DOCKED_IDLE) {
                enter(drone, DroneState.DOCKED_IDLE);
                fleet.dirty = true;
            }
            return;
        }
        if (drone.state != DroneState.DOCKED_CHARGING) {
            enter(drone, DroneState.DOCKED_CHARGING);
        }
        if (power.draw(fleet.ship, bay.site, drone.cls.chargingWatts(), now)) {
            drone.battery = Math.min(capacity, drone.battery + drone.cls.chargePerTick());
            if (drone.fault == DroneFaultCode.NO_POWER) {
                drone.fault = null;
            }
        } else {
            drone.fault = DroneFaultCode.NO_POWER;
        }
    }

    private void service(Fleet fleet, Bay bay, Drone drone, TickStamp now) {
        if (!power.draw(fleet.ship, bay.site, DroneServicingCost.WATTS, now)) {
            drone.fault = DroneFaultCode.NO_POWER;
            drone.stateTicks--;
            return;
        }
        drone.fault = null;
        if (drone.stateTicks >= drone.serviceBill.ticks()) {
            drone.health = drone.cls.maxHealth();
            drone.serviceBill = null;
            drone.wantsService = false;
            enter(drone, DroneState.DOCKED_CHARGING);
            fleet.dirty = true;
        }
    }

    private void transit(Fleet fleet, Drone drone, TickStamp now) {
        if (drone.paused || now.tick() < drone.retryAt) {
            return;
        }
        if (drone.assignment == null) {
            enter(drone, DroneState.HOLDING);
            return;
        }
        if (yieldTraffic(fleet, drone, now)) {
            return;
        }
        if (drone.route == null) {
            if (keepsHold(fleet, drone, now)) {
                return;
            }
            DroneNavigator.Request request = new DroneNavigator.Request(fleet.ship, drone.pose.containingCell(),
                    drone.assignment.cell, drone.cls.grade(), false);
            DroneNavigator.Plan plan = drone.round == null
                    ? plan(drone, request.startingAt(departure(fleet, drone, now)), now)
                    : planRound(drone, request, now);
            if (plan instanceof DroneNavigator.Plan.Found found) {
                drone.setRoute(found.path());
                drone.round = null;
                routeReady(drone);
                cancelSearch(drone);
            } else if (plan instanceof DroneNavigator.Plan.Pending pending) {
                waiting(fleet, drone, status(pending.reason()), now);
            } else if (plan instanceof DroneNavigator.Plan.Unreachable denied
                    && !noWayRound(fleet, drone, denied, now)) {
                failedPlan(fleet, drone, denied, now, false);
            }
            return;
        }
        if (fly(fleet, drone, now, null)) {
            BlockCell staging = drone.route.get(drone.route.size() - 1);
            ModelPoint station = DroneNavigator.workStation(drone.assignment.cell, staging, drone.cls.grade());
            DroneNavigator.Clearance clearance = navigator.sweep(fleet.ship, drone.pose, station,
                    drone.cls.grade(), now);
            if (!clearance(fleet, drone, clearance, station, now)) {
                return;
            }
            var remaining = station.minus(drone.pose);
            double distance = remaining.length();
            ModelPoint next = distance > .08 ? drone.pose.plus(remaining.scaled(.08 / distance)) : station;
            if (!reserveMovement(fleet, drone, next, now)) {
                return;
            }
            if (distance > .08) {
                drone.pose = next;
            } else {
                drone.pose = station;
                enter(drone, DroneState.SCANNING);
            }
            progressed(drone);
        }
    }

    /** Preserve the usual first waypoint when clear, otherwise use an already checked link from the real mouth. */
    private DroneNavigator.Departure launchDeparture(Fleet fleet, Bay bay, Drone drone, BlockCell target,
            TickStamp now) {
        DroneNavigator.Request request = new DroneNavigator.Request(fleet.ship, bay.site.mouth(), target,
                drone.cls.grade(), false);
        DroneNavigator.Clearance preferred = navigator.sweep(fleet.ship, bay.site.mouthPosition(),
                bay.site.mouth().centreInModel(), drone.cls.grade(), now);
        if (preferred == DroneNavigator.Clearance.CLEAR) {
            return new DroneNavigator.Departure(Optional.of(bay.site.mouth()), preferred);
        }
        DroneNavigator.Departure fallback = navigator.selectDeparture(request, bay.site.mouthPosition(), now);
        if (fallback.clearance() == DroneNavigator.Clearance.BLOCKED
                && (preferred == DroneNavigator.Clearance.UNKNOWN || preferred == DroneNavigator.Clearance.DEFERRED)) {
            // An even-width mouth's preferred cell can be diagonal, outside the seven fallback candidates.
            return new DroneNavigator.Departure(Optional.empty(), preferred);
        }
        return fallback;
    }

    /** Recheck a mission after loading/power-up, while it can still be cancelled safely in its cradle. */
    private boolean validateDeparture(Fleet fleet, Bay bay, Drone drone, TickStamp now) {
        if (drone.assignment == null || now.tick() < drone.retryAt) {
            return false;
        }
        if (deferLaunchForReturn(fleet, drone, bay)) {
            return false;
        }
        DroneNavigator.Departure departure = launchDeparture(fleet, bay, drone, drone.assignment.cell, now);
        DroneNavigator.Plan result;
        if (departure.clearance() == DroneNavigator.Clearance.BLOCKED) {
            result = new DroneNavigator.Plan.Unreachable(DroneNavigator.FailureReason.START_BLOCKED, false);
        } else if (departure.cell().isEmpty()) {
            waiting(fleet, drone, DroneNavigationStatus.WAITING_AIRSPACE, now);
            return false;
        } else {
            result = plan(drone, new DroneNavigator.Request(fleet.ship, departure.cell().orElseThrow(),
                    drone.assignment.cell, drone.cls.grade(), false), now);
        }
        if (result instanceof DroneNavigator.Plan.Pending pending) {
            waiting(fleet, drone, status(pending.reason()), now);
            return false;
        }
        if (result instanceof DroneNavigator.Plan.Unreachable denied) {
            DroneFaultCode fault = navigationFault(denied.reason());
            cancelSearch(drone);
            if (denied.reason() == DroneNavigator.FailureReason.SEARCH_LIMIT
                    && ++drone.limitRetries < MAX_LIMIT_RETRIES) {
                drone.retryAt = now.tick() + NAVIGATION_RETRY_TICKS;
                waiting(fleet, drone, DroneNavigationStatus.SEARCH_LIMIT, now);
                return false;
            }
            abandon(fleet, drone, fault, tuning.unreachableCooldownTicks());
            abortLaunch(fleet, drone);
            drone.fault = fault;
            return false;
        }
        List<BlockCell> path = ((DroneNavigator.Plan.Found) result).path();
        if (!refreshRecoveryEstimate(fleet, bay, drone, now)) {
            drone.fault = DroneFaultCode.BAY_INTERLOCK;
            waiting(fleet, drone, DroneNavigationStatus.WAITING_AIRSPACE, now);
            return false;
        }
        long home = launchFlightEstimate(drone.cls, bay.site, path);
        long required = 2 * home + DroneBayTravel.end(bay.site) + tuning.holdingTicks() + tuning.scanTicks()
                + tuning.retractTicks() + tuning.clampTicks() + drone.recoveryDelayTicks;
        Optional<RepairTask> work = board.tasks(fleet.handle).stream()
                .filter(task -> task.id().equals(drone.assignment.task)).findFirst();
        required += work.map(task -> task.recipe().requiredTicks()).orElse(0);
        if (drone.battery - required * drone.cls.flightDrainPerTick() < reserveCharge(fleet, drone)) {
            abortLaunch(fleet, drone);
            drone.fault = DroneFaultCode.BATTERY_LOW;
            return false;
        }
        List<BlockCell> route = new ArrayList<>();
        route.add(bay.site.dock());
        route.addAll(path);
        drone.setRoute(route);
        drone.routeIndex = 1;
        drone.verifiedReturnTicks = home;
        cancelSearch(drone);
        routeReady(drone);
        return true;
    }

    private void beginRepair(Fleet fleet, Drone drone, TickStamp now) {
        Assignment work = drone.assignment;
        if (work == null) {
            enter(drone, DroneState.HOLDING);
            return;
        }
        RepairActionKey key = new RepairActionKey(drone.id.actor(), fleet.nextSequence++);
        enter(drone, DroneState.REPAIRING);
        drone.action = key;
        RepairResult result = board.start(new RepairRequest(key, work.task, work.target), now);
        if (result.status() == RepairStatus.REFUSED || result.status() == RepairStatus.INTERRUPTED) {
            drone.action = null;
            if (retryWorkClearance(fleet, drone, result.fault(), now)) {
                return;
            }
            abandon(fleet, drone, faultOf(result.fault().orElse(RepairFaultCode.INTERRUPTED)),
                    tuning.unreachableCooldownTicks());
            enter(drone, DroneState.RETRACT_TOOLS);
        }
    }

    private void pollRepair(Fleet fleet, Drone drone) {
        if (drone.action == null) {
            enter(drone, DroneState.RETRACT_TOOLS);
            return;
        }
        Optional<RepairResult> result = board.resultOf(drone.action);
        RepairStatus status = result.map(RepairResult::status).orElse(RepairStatus.INTERRUPTED);
        if (status == RepairStatus.STARTED || status == RepairStatus.READY_TO_COMMIT) {
            return;
        }
        drone.action = null;
        if (status == RepairStatus.COMPLETED) {
            repairsCompleted++;
            drone.inspected = drone.assignment;
            release(fleet, drone);
            drone.fault = null;
        } else {
            if (retryWorkClearance(fleet, drone, result.flatMap(RepairResult::fault), lastTick)) {
                return;
            }
            abandon(fleet, drone, faultOf(result.flatMap(RepairResult::fault).orElse(RepairFaultCode.INTERRUPTED)),
                    tuning.unreachableCooldownTicks());
        }
        enter(drone, status == RepairStatus.COMPLETED ? DroneState.VERIFYING : DroneState.RETRACT_TOOLS);
        fleet.dirty = true;
    }

    /** Keep a temporary work-station obstruction from turning a paid mission into an unrelated new launch. */
    private boolean workReady(Fleet fleet, Drone drone, TickStamp now) {
        if (drone.assignment == null || drone.action != null && board.resultOf(drone.action)
                .map(result -> result.status() == RepairStatus.COMPLETED).orElse(false)) {
            return true;
        }
        DroneNavigator.Clearance safe = workClearance(fleet.ship, drone, drone.assignment.cell, now);
        if (safe == DroneNavigator.Clearance.CLEAR) {
            drone.navigation = DroneNavigationStatus.IDLE;
            drone.waitStarted = -1;
            return true;
        }
        if (drone.action != null) {
            RepairActionKey action = drone.action;
            drone.action = null;
            board.interruptActor(drone.id.actor(), RepairFaultCode.INTERRUPTED);
            refundEscrow(action);
        }
        drone.lostWorkClearance = safe;
        retryWorkClearance(fleet, drone, Optional.of(RepairFaultCode.OUT_OF_RANGE), now);
        return false;
    }

    private DroneNavigator.Clearance workClearance(ShipKey ship, Drone drone, BlockCell target, TickStamp now) {
        DroneNavigator.Clearance body = navigator.sweep(ship, drone.pose, drone.pose, drone.cls.grade(), now);
        return body == DroneNavigator.Clearance.CLEAR
                ? navigator.workClearance(ship, target, drone.pose, drone.cls.grade(), now) : body;
    }

    private boolean retryWorkClearance(Fleet fleet, Drone drone, Optional<RepairFaultCode> fault, TickStamp now) {
        if (drone.assignment == null || drone.lostWorkClearance == null
                || fault.orElse(null) != RepairFaultCode.OUT_OF_RANGE) {
            return false;
        }
        DroneNavigator.Clearance lost = drone.lostWorkClearance;
        drone.lostWorkClearance = null;
        drone.route = null;
        drone.replans++;
        enter(drone, lost == DroneNavigator.Clearance.BLOCKED ? DroneState.TRANSIT : DroneState.SCANNING);
        waiting(fleet, drone, lost == DroneNavigator.Clearance.BLOCKED ? DroneNavigationStatus.REPLANNING
                : lost == DroneNavigator.Clearance.UNKNOWN ? DroneNavigationStatus.WAITING_AIRSPACE
                        : DroneNavigationStatus.WAITING_BUDGET, now);
        return true;
    }

    private void homeward(Fleet fleet, Bay bay, Drone drone, TickStamp now) {
        if (drone.paused && drone.state != DroneState.EMERGENCY_RECALL && drone.state != DroneState.DAMAGED) {
            return;
        }
        if (now.tick() < drone.retryAt || yieldTraffic(fleet, drone, now)) {
            return;
        }
        if (drone.route == null) {
            if (keepsHold(fleet, drone, now)) {
                return;
            }
            DroneNavigator.Request request = new DroneNavigator.Request(fleet.ship, drone.pose.containingCell(),
                    bay.site.mouth(), drone.cls.grade(), true, drone.state == DroneState.DAMAGED)
                    .arrivingAt(bay.site.mouthPosition());
            Optional<BlockCell> from = navigator.departureAvoiding(request, drone.pose, now);
            if (from.isEmpty()) {
                waiting(fleet, drone, DroneNavigationStatus.WAITING_AIRSPACE, now);
                return;
            }
            DroneNavigator.Plan plan = drone.round == null
                    ? plan(drone, request.startingAt(from.orElseThrow()), now) : planRound(drone, request, now);
            if (plan instanceof DroneNavigator.Plan.Found found) {
                drone.setRoute(found.path());
                drone.round = null;
                drone.verifiedReturnTicks = flightEstimate(drone.cls, found.path());
                routeReady(drone);
                cancelSearch(drone);
            } else if (plan instanceof DroneNavigator.Plan.Pending pending) {
                waiting(fleet, drone, status(pending.reason()), now);
            } else if (plan instanceof DroneNavigator.Plan.Unreachable denied
                    && !noWayRound(fleet, drone, denied, now)) {
                failedPlan(fleet, drone, denied, now, true);
            }
            return;
        }
        if (fly(fleet, drone, now, bay.site)) {
            drone.setRoute(List.of(bay.site.mouth(), bay.site.dock()));
            enter(drone, DroneState.DOCKING);
        }
    }

    private BlockCell departure(Fleet fleet, Drone drone, TickStamp now) {
        return navigator.departure(fleet.ship, drone.pose, DroneEnvelope.of(drone.cls.grade(),
                drone.state == DroneState.DAMAGED), now);
    }

    /** Moves along the route; returns whether it arrived at the route's end. */
    private boolean fly(Fleet fleet, Drone drone, TickStamp now, DroneBaySite returnBay) {
        if (drone.route == null) {
            return false;
        }
        double cruise = drone.cls.blocksPerTick(drone.state == DroneState.DAMAGED);
        double acceleration = cruise / drone.cls.rampTicks();
        if (drone.routeIndex >= drone.route.size()) {
            return true;
        }
        BlockCell next = drone.route.get(drone.routeIndex);
        // An even-width shaft has its centre between four cells. Meet the lift on its actual axis.
        ModelPoint goal = returnBay != null && drone.routeIndex + 1 == drone.route.size()
                ? returnBay.mouthPosition() : next.centreInModel();
        double dx = goal.x() - drone.pose.x();
        double dy = goal.y() - drone.pose.y();
        double dz = goal.z() - drone.pose.z();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1e-8) {
            drone.routeIndex++;
            return drone.routeIndex >= drone.route.size();
        }
        // Recheck the body swept from the actual pose before moving, including changes within the current box.
        DroneNavigator.Clearance clearance = navigator.sweep(fleet.ship, drone.pose, goal,
                DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now);
        if (!clearance(fleet, drone, clearance, goal, now)) {
            return false;
        }
        boolean turnOrStop = drone.routeIndex + 1 == drone.route.size();
        if (!turnOrStop) {
            BlockCell after = drone.route.get(drone.routeIndex + 1);
            turnOrStop = (after.x() - next.x()) * dx + (after.y() - next.y()) * dy
                    + (after.z() - next.z()) * dz <= 0;
        }
        double limit = turnOrStop ? Math.min(cruise, Math.sqrt(2 * acceleration * distance)) : cruise;
        drone.speed = Math.min(drone.speed + acceleration, limit);
        double fraction = Math.min(1, drone.speed / distance);
        ModelPoint nextPose = new ModelPoint(drone.pose.x() + dx * fraction,
                drone.pose.y() + dy * fraction, drone.pose.z() + dz * fraction);
        if (!reserveMovement(fleet, drone, nextPose, now)) {
            return false;
        }
        if (drone.speed >= distance) {
            drone.pose = goal;
            drone.routeIndex++;
            if (turnOrStop) {
                drone.speed = 0;
            }
        } else {
            drone.pose = nextPose;
        }
        progressed(drone);
        return drone.routeIndex >= drone.route.size();
    }

    private DroneNavigator.Plan plan(Drone drone, DroneNavigator.Request request, TickStamp now) {
        request = request.ownedBy(drone.id.value());
        if (!request.equals(drone.search)) {
            cancelSearch(drone);
            drone.search = request;
        }
        DroneNavigator.Plan result = navigator.plan(request, now);
        navigator.diagnostics(request).ifPresent(d -> {
            drone.expandedNodes = (int) Math.min(Integer.MAX_VALUE, d.expanded());
            d.obstruction().ifPresent(cell -> drone.obstruction = cell.centreInModel());
        });
        return result;
    }

    private void cancelSearch(Drone drone) {
        if (drone.search != null) {
            navigator.cancel(drone.search);
            drone.search = null;
        }
    }

    private void clearPlanning(Drone drone) {
        cancelSearch(drone);
        drone.plannedTask = null;
        drone.plannedPath = null;
        drone.plannedFrom = null;
        drone.cargoWaitStarted = -1;
        drone.cargoReadyItems = 0;
    }

    private static DroneNavigationStatus status(DroneNavigator.WaitReason reason) {
        return switch (reason) {
            case AIRSPACE_UNKNOWN -> DroneNavigationStatus.WAITING_AIRSPACE;
            case GEOMETRY_CHANGED -> DroneNavigationStatus.REPLANNING;
            case SEARCH_EXPANDING -> DroneNavigationStatus.PLANNING;
            case BUDGET, CAPACITY -> DroneNavigationStatus.WAITING_BUDGET;
        };
    }

    /** A pending route retains its job and cargo. Only bounded no-progress time or energy aborts the mission. */
    private boolean waiting(Fleet fleet, Drone drone, DroneNavigationStatus status, TickStamp now) {
        drone.navigation = status;
        drone.speed = 0;
        if (drone.waitStarted < 0) {
            drone.waitStarted = now.tick();
        }
        if (now.tick() - drone.waitStarted < MAX_NAVIGATION_WAIT_TICKS) {
            return true;
        }
        drone.navigation = DroneNavigationStatus.WAIT_TIMEOUT;
        drone.fault = DroneFaultCode.NAVIGATION_TIMEOUT;
        cancelSearch(drone);
        drone.retryAt = now.tick() + NAVIGATION_RETRY_TICKS;
        if (drone.assignment != null) {
            boolean inBay = drone.state.docked();
            abandon(fleet, drone, DroneFaultCode.NAVIGATION_TIMEOUT, tuning.unreachableCooldownTicks());
            if (inBay) {
                abortLaunch(fleet, drone);
                drone.fault = DroneFaultCode.NAVIGATION_TIMEOUT;
            } else {
                goHome(drone, DroneState.RETURN_APPROACH);
            }
        } else if (drone.state.docked()) {
            if (drone.plannedTask != null) {
                fleet.routeCooldown.put(new Attempt(drone.id, drone.plannedTask),
                        now.tick() + tuning.unreachableCooldownTicks());
            }
            clearPlanning(drone);
        } else if (drone.state.homebound()) {
            // Unavailable data is not evidence that the bay is unreachable. Keep a paced retry and the battery guard.
            drone.waitStarted = now.tick();
        }
        return false;
    }

    private void failedPlan(Fleet fleet, Drone drone, DroneNavigator.Plan.Unreachable denied, TickStamp now,
            boolean returning) {
        cancelSearch(drone);
        drone.navigation = switch (denied.reason()) {
            case START_BLOCKED -> DroneNavigationStatus.START_BLOCKED;
            case NO_WORK_POSITION -> DroneNavigationStatus.NO_WORK_POSITION;
            case NO_ROUTE -> DroneNavigationStatus.NO_ROUTE;
            case SEARCH_LIMIT -> DroneNavigationStatus.SEARCH_LIMIT;
        };
        DroneFaultCode fault = navigationFault(denied.reason());
        drone.fault = fault;
        if (returning) {
            drone.retryAt = now.tick() + NAVIGATION_RETRY_TICKS;
            if (++drone.returnAttempts >= tuning.maxReturnAttempts()) {
                adrift(fleet, drone);
            }
        } else if ((denied.reason() == DroneNavigator.FailureReason.SEARCH_LIMIT
                || denied.reason() == DroneNavigator.FailureReason.START_BLOCKED)
                && ++drone.limitRetries < MAX_LIMIT_RETRIES) {
            drone.replans++;
            drone.retryAt = now.tick() + NAVIGATION_RETRY_TICKS;
            waiting(fleet, drone, drone.navigation, now);
        } else {
            abandon(fleet, drone, fault, tuning.unreachableCooldownTicks());
            enter(drone, DroneState.HOLDING);
        }
    }

    private static DroneFaultCode navigationFault(DroneNavigator.FailureReason reason) {
        return switch (reason) {
            case START_BLOCKED -> DroneFaultCode.NAVIGATION_START_BLOCKED;
            case NO_WORK_POSITION -> DroneFaultCode.NO_WORK_POSITION;
            case NO_ROUTE -> DroneFaultCode.UNREACHABLE;
            case SEARCH_LIMIT -> DroneFaultCode.NAVIGATION_LIMIT;
        };
    }

    private static boolean navigationFault(DroneFaultCode fault) {
        return fault == DroneFaultCode.UNREACHABLE || fault == DroneFaultCode.NAVIGATION_START_BLOCKED
                || fault == DroneFaultCode.NO_WORK_POSITION || fault == DroneFaultCode.NAVIGATION_LIMIT
                || fault == DroneFaultCode.NAVIGATION_TIMEOUT;
    }

    private boolean clearance(Fleet fleet, Drone drone, DroneNavigator.Clearance result, ModelPoint goal,
            TickStamp now) {
        if (result == DroneNavigator.Clearance.CLEAR) {
            return true;
        }
        if (result == DroneNavigator.Clearance.BLOCKED) {
            drone.route = null;
            drone.obstruction = goal;
            drone.replans++;
            cancelSearch(drone);
            waiting(fleet, drone, DroneNavigationStatus.REPLANNING, now);
            return false;
        }
        waiting(fleet, drone, result == DroneNavigator.Clearance.UNKNOWN
                ? DroneNavigationStatus.WAITING_AIRSPACE : DroneNavigationStatus.WAITING_BUDGET, now);
        return false;
    }

    private static void routeReady(Drone drone) {
        drone.navigation = drone.state.homebound() ? DroneNavigationStatus.RETURNING : DroneNavigationStatus.FLYING;
        drone.limitRetries = 0;
        if (navigationFault(drone.fault)) {
            drone.fault = null;
        }
    }

    private static void progressed(Drone drone) {
        routeReady(drone);
        drone.waitStarted = -1;
        drone.trafficWaitStarted = -1;
        drone.obstruction = null;
    }

    private static Drone trafficBlocker(Fleet fleet, Drone drone, ModelPoint goal) {
        for (Drone other : fleet.drones.values()) {
            if (other != drone && other.state != DroneState.DESTROYED && crosses(fleet, drone, goal, other)) {
                return other;
            }
        }
        return null;
    }

    /** A nearer drone can hide the owner in the first-blocker search. A yielding route must clear both. */
    private static boolean crosses(Fleet fleet, Drone drone, ModelPoint goal, Drone other) {
        Motion moved = fleet.movements.getOrDefault(other.id, new Motion(other.pose, other.pose));
        return DroneTraffic.conflicts(drone.pose, goal, bounds(drone), moved.from, moved.to, bounds(other));
    }

    private boolean reserveMovement(Fleet fleet, Drone drone, ModelPoint goal, TickStamp now) {
        return reserveMovement(fleet, drone, goal, now, false);
    }

    private boolean reserveMovement(Fleet fleet, Drone drone, ModelPoint goal, TickStamp now, boolean exitingBay) {
        DroneAirframeBounds body = DroneAirframeBounds.of(drone.cls.grade(), drone.state == DroneState.DAMAGED);
        for (Drone owner : fleet.drones.values()) {
            if (owner == drone || !constrained(owner)) {
                continue;
            }
            for (BlockRegion region : DroneBayTravel.clearanceRegions(fleet.bays.get(owner.bay).site)) {
                if (DroneTraffic.intersects(drone.pose, goal, body, region)
                        && !(exitingBay && DroneTraffic.intersects(drone.pose, drone.pose, body, region))) {
                    requestBayYield(fleet, drone, owner, now);
                    waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
                    return false;
                }
            }
        }
        Drone claimant = exitingBay || drone.yieldTo != null ? null : claimant(fleet, drone, goal);
        Drone blocker = claimant != null ? claimant : trafficBlocker(fleet, drone, goal);
        if (blocker == null) {
            Motion previous = fleet.movements.get(drone.id);
            fleet.movements.put(drone.id, new Motion(previous == null ? drone.pose : previous.from, goal));
            return true;
        }
        drone.obstruction = blocker.pose;
        drone.heldUpBy = blocker.id;
        drone.heldUpTick = now.tick();
        if (drone.trafficWaitStarted < 0) {
            drone.trafficWaitStarted = now.tick();
        }
        if (waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now)) {
            settle(fleet, drone, blocker, claimant != null, now);
        }
        return false;
    }

    /** Flies itself and may be asked for room. The bays' own movement has its own rules. */
    private static boolean steers(Drone drone) {
        return (drone.state == DroneState.TRANSIT || drone.state.homebound() && drone.state != DroneState.DOCKING
                && drone.state != DroneState.RECOVERING) && !drone.tethered && !drone.carrierBlocked
                && (!drone.paused || drone.state == DroneState.EMERGENCY_RECALL || drone.state == DroneState.DAMAGED);
    }

    /**
     * Who goes first where two drones meet. The order is fixed, so a pair can never swap places: a drone with proof
     * that it cannot get out of the way, then the homebound, then the lower slot. A drone that makes room acts for
     * the one it makes room for.
     */
    private static boolean outranks(Fleet fleet, Drone a, Drone b) {
        Drone first = actingFor(fleet, a), second = actingFor(fleet, b);
        if (first == second) {
            if (first == a || first == b) {
                return first == a;
            }
            first = a;
            second = b;
        }
        if (first.cornered != second.cornered) {
            return first.cornered;
        }
        return first.state.homebound() == second.state.homebound() ? first.id.value() < second.id.value()
                : first.state.homebound();
    }

    private static Drone actingFor(Fleet fleet, Drone drone) {
        Drone at = drone;
        for (int i = 0; i < fleet.drones.size() && at.yieldTo != null; i++) {
            Drone owner = fleet.drones.get(at.yieldTo);
            if (owner == null || !steers(owner)) {
                break;
            }
            at = owner;
        }
        return at;
    }

    /** The straight legs a drone is about to fly, its last approach included. */
    private static List<ReservedSpace> legs(Fleet fleet, Drone drone, double reach) {
        List<ModelPoint> turns = turns(fleet, drone, reach);
        List<ReservedSpace> legs = new ArrayList<>();
        ModelPoint from = drone.pose;
        for (ModelPoint to : turns) {
            legs.add(ReservedSpace.swept(from, to, bounds(drone)));
            from = to;
        }
        return legs;
    }

    private static List<ModelPoint> turns(Fleet fleet, Drone drone, double reach) {
        if (drone.yieldGoal != null) {
            return drone.yieldGoal.equals(drone.pose) ? List.of() : List.of(drone.yieldGoal);
        }
        if (drone.route == null) {
            return List.of();
        }
        List<ModelPoint> turns = new ArrayList<>();
        ModelPoint from = drone.pose;
        ModelPoint at = null;
        double flown = 0;
        int last = drone.route.size() - 1;
        for (int i = drone.routeIndex; i <= last + 1 && flown < reach
                && turns.size() < DroneNavigator.MAX_RESERVED_REGIONS; i++) {
            ModelPoint next;
            if (i <= last) {
                next = i == last && drone.state.homebound() ? fleet.bays.get(drone.bay).site.mouthPosition()
                        : drone.route.get(i).centreInModel();
            } else if (drone.state.homebound() || drone.assignment == null) {
                break;
            } else {
                next = DroneNavigator.workStation(drone.assignment.cell, drone.route.get(last), drone.cls.grade());
            }
            if (at != null && !straight(from, at, next)) {
                turns.add(at);
                from = at;
            }
            flown += next.minus(at == null ? from : at).length();
            at = next;
        }
        if (at != null) {
            turns.add(at);
        }
        return turns;
    }

    private static boolean straight(ModelPoint from, ModelPoint at, ModelPoint next) {
        var before = at.minus(from);
        var after = next.minus(at);
        double along = before.x() * after.x() + before.y() * after.y() + before.z() * after.z();
        return along >= before.length() * after.length() * (1 - 1e-9);
    }

    private static DroneAirframeBounds bounds(Drone drone) {
        return DroneAirframeBounds.of(drone.cls.grade(), drone.state == DroneState.DAMAGED);
    }

    /** The higher drone whose claimed flight this step would enter. One already inside may go on and leave it. */
    private static Drone claimant(Fleet fleet, Drone drone, ModelPoint goal) {
        for (Drone other : fleet.drones.values()) {
            if (other == drone || !steers(other) || !outranks(fleet, other, drone)) {
                continue;
            }
            List<ReservedSpace> claim = legs(fleet, other, CLAIM_REACH);
            if (within(drone.pose, goal, bounds(drone), claim)
                    && !within(drone.pose, drone.pose, bounds(drone), claim)) {
                return other;
            }
        }
        return null;
    }

    private static boolean within(ModelPoint from, ModelPoint to, DroneAirframeBounds body,
            List<ReservedSpace> spaces) {
        return spaces.stream().anyMatch(space -> DroneTraffic.intersects(from, to, body, space));
    }

    private static boolean stands(Drone drone, TickStamp now) {
        return now.tick() - drone.stoodSince >= TRAFFIC_YIELD_TICKS;
    }

    /** Ends a stop: the lower drone makes room, and nobody waits beside one that has no reason to move. */
    private void settle(Fleet fleet, Drone drone, Drone blocker, boolean claimed, TickStamp now) {
        boolean faced = drone.id.equals(blocker.heldUpBy) && now.tick() - blocker.heldUpTick <= 1;
        boolean longStop = now.tick() - drone.trafficWaitStarted >= TRAFFIC_YIELD_TICKS && stands(blocker, now);
        if (steers(blocker) && outranks(fleet, drone, blocker)) {
            if (faced || longStop) {
                makeRoom(fleet, blocker, drone, now);
            }
        } else if (drone.yieldTo == null && drone.bayYieldOwner == null) {
            if (faced && steers(blocker)) {
                makeRoom(fleet, drone, blocker, now);
            } else if (longStop && drone.yieldGoal == null) {
                goRound(fleet, drone, claimed, now);
            }
        }
    }

    /** One place to make room at, or none; an answer is proven only when no candidate waits for geometry or budget. */
    private record Hold(ModelPoint at, boolean proven) {
    }

    /**
     * Sends a drone out of a higher one's way: clear of every higher drone's route if there is such a place, else of
     * this one's. A passage without a side is left ahead of the owner. A drone with no way out at all goes first.
     */
    private void makeRoom(Fleet fleet, Drone drone, Drone owner, TickStamp now) {
        if (drone.yieldTo != null) {
            return;
        }
        List<ReservedSpace> bays = activeBayRegions(fleet).stream().map(ReservedSpace::of).toList();
        List<ReservedSpace> every = new ArrayList<>(bays);
        for (Drone other : fleet.drones.values()) {
            if (other != drone && steers(other) && outranks(fleet, other, drone)) {
                every.addAll(legs(fleet, other, Double.MAX_VALUE));
            }
        }
        List<ReservedSpace> own = new ArrayList<>(bays);
        own.addAll(legs(fleet, owner, Double.MAX_VALUE));
        Hold hold = hold(fleet, drone, owner, drone.pose, every, now);
        // A blocked fallback cannot prove that an earlier, unobserved escape was blocked too.
        boolean proven = hold.proven;
        if (hold.at == null) {
            hold = hold(fleet, drone, owner, drone.pose, own, now);
            proven &= hold.proven;
        }
        if (hold.at == null) {
            hold = ahead(fleet, drone, owner, own, now);
            proven &= hold.proven;
        }
        if (hold.at == null || hold.at.equals(drone.pose)) {
            drone.cornered |= hold.at == null && proven;
            return;
        }
        drone.yieldTo = owner.id;
        drone.yieldGoal = hold.at;
        drone.retryAt = 0;
        drone.round = null;
        cancelSearch(drone);
    }

    private Hold hold(Fleet fleet, Drone drone, Drone owner, ModelPoint from, List<ReservedSpace> taken,
            TickStamp now) {
        ModelPoint crowded = null;
        boolean proven = true;
        for (ModelPoint at : DroneTraffic.holds(from, bounds(drone), taken)) {
            DroneNavigator.Clearance clear = navigator.sweep(fleet.ship, from, at,
                    DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now);
            if (clear == DroneNavigator.Clearance.CLEAR) {
                Drone body = trafficBlocker(fleet, drone, at);
                if (body == null) {
                    return new Hold(at, true);
                }
                if (crowded == null && body != owner && !crosses(fleet, drone, at, owner)) {
                    crowded = at;
                }
            }
            proven &= clear == DroneNavigator.Clearance.CLEAR || clear == DroneNavigator.Clearance.BLOCKED;
        }
        return new Hold(crowded, proven);
    }

    /** Along the owner's own route, ahead of it, to the first place with a side to step into. */
    private Hold ahead(Fleet fleet, Drone drone, Drone owner, List<ReservedSpace> route, TickStamp now) {
        ModelPoint from = owner.pose;
        ModelPoint furthest = null;
        boolean proven = true;
        double stride = 2 * bounds(drone).radius();
        for (ModelPoint turn : turns(fleet, owner, Double.MAX_VALUE)) {
            var leg = turn.minus(from);
            int strides = Math.max(1, (int) Math.ceil(leg.length() / stride));
            for (int i = 1; i <= strides; i++) {
                ModelPoint at = from.plus(leg.scaled((double) i / strides));
                if (at.minus(drone.pose).length() > DroneTraffic.MAX_HOLD_DISTANCE) {
                    return new Hold(furthest, proven);
                }
                if (crosses(fleet, drone, at, owner)) {
                    continue;
                }
                DroneNavigator.Clearance clear = navigator.sweep(fleet.ship, drone.pose, at,
                        DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now);
                proven &= clear == DroneNavigator.Clearance.CLEAR || clear == DroneNavigator.Clearance.BLOCKED;
                if (clear != DroneNavigator.Clearance.CLEAR) {
                    continue;
                }
                if (at.minus(drone.pose).length() > stride / 2) {
                    furthest = at;
                }
                Hold side = hold(fleet, drone, owner, at, route, now);
                proven &= side.proven;
                if (side.at != null) {
                    return new Hold(at, true);
                }
            }
            from = turn;
        }
        return new Hold(furthest, proven);
    }

    /** Steps back from a body that stands, then plans round it and everything else that stands. */
    private void goRound(Fleet fleet, Drone drone, boolean claimed, TickStamp now) {
        drone.round = surroundings(fleet, drone, now);
        drone.holdUntil = 0;
        drone.route = null;
        drone.replans++;
        cancelSearch(drone);
        if (!claimed) {
            stepAside(fleet, drone, now);
        }
    }

    /** The first clear step of two radii and a half block, or none. */
    private void stepAside(Fleet fleet, Drone drone, TickStamp now) {
        double offset = 2 * bounds(drone).radius() + .5;
        double[][] directions = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        for (double[] direction : directions) {
            ModelPoint hold = new ModelPoint(drone.pose.x() + direction[0] * offset,
                    drone.pose.y() + direction[1] * offset, drone.pose.z() + direction[2] * offset);
            if (trafficBlocker(fleet, drone, hold) == null && claimant(fleet, drone, hold) == null
                    && navigator.sweep(fleet.ship, drone.pose, hold,
                            DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now)
                            == DroneNavigator.Clearance.CLEAR) {
                drone.yieldGoal = hold;
                break;
            }
        }
    }

    /** What a new route must leave alone, or null: bays in use, and bodies that stopped and will not make room. */
    private static Surroundings surroundings(Fleet fleet, Drone drone, TickStamp now) {
        List<Standing> standing = new ArrayList<>();
        List<ReservedSpace> bodies = new ArrayList<>();
        List<ReservedSpace> claims = new ArrayList<>();
        for (Drone other : fleet.drones.values()) {
            if (other == drone || other.state == DroneState.DESTROYED || !stands(other, now)
                    || steers(other) && outranks(fleet, drone, other)) {
                continue;
            }
            standing.add(new Standing(other.id, other.pose));
            bodies.add(ReservedSpace.swept(other.pose, other.pose, bounds(other)));
            if (steers(other)) {
                // A drone already inside a claimed leg may leave through it, as it may when it flies.
                legs(fleet, other, CLAIM_REACH).stream()
                        .filter(leg -> !within(drone.pose, drone.pose, bounds(drone), List.of(leg)))
                        .forEach(claims::add);
            }
        }
        List<BlockRegion> bays = activeBayRegions(fleet);
        if (bays.isEmpty() && standing.isEmpty()) {
            return null;
        }
        bodies.addAll(claims);
        int room = Math.max(0, DroneNavigator.MAX_RESERVED_REGIONS - bays.size());
        return new Surroundings(bays, standing, bodies.stream().limit(room).toList());
    }

    /** Keep a multi-tick search until a bay changes or a body moves or disappears. */
    private boolean lookedAgain(Fleet fleet, Drone drone, TickStamp now) {
        if (drone.round != null && drone.round.bays.equals(activeBayRegions(fleet)) && drone.round.standing.stream()
                .allMatch(seen -> seen.stillPresent(fleet))) {
            return false;
        }
        cancelSearch(drone);
        drone.round = surroundings(fleet, drone, now);
        return true;
    }

    /** Whether the last look showed no way round and nothing has changed since. */
    private boolean keepsHold(Fleet fleet, Drone drone, TickStamp now) {
        if (drone.round == null || lookedAgain(fleet, drone, now) || now.tick() >= drone.holdUntil) {
            return false;
        }
        waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
        return true;
    }

    private boolean noWayRound(Fleet fleet, Drone drone, DroneNavigator.Plan.Unreachable denied, TickStamp now) {
        if (drone.round == null) {
            return false;
        }
        cancelSearch(drone);
        if (denied.reason() == DroneNavigator.FailureReason.START_BLOCKED) {
            // So close to two bodies that no whole cell beside it clears both: the next plan needs another start.
            stepAside(fleet, drone, now);
        }
        drone.holdUntil = now.tick() + ROUND_RETRY_TICKS;
        waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
        return true;
    }

    private DroneNavigator.Plan planRound(Drone drone, DroneNavigator.Request request, TickStamp now) {
        DroneNavigator.Request round = request.avoiding(drone.round.bays).avoidingSpaces(drone.round.spaces);
        DroneNavigator.Departure from = navigator.selectDeparture(round, drone.pose, now);
        if (from.cell().isPresent()) {
            return plan(drone, round.startingAt(from.cell().orElseThrow()), now);
        }
        return from.clearance() == DroneNavigator.Clearance.BLOCKED
                ? new DroneNavigator.Plan.Unreachable(DroneNavigator.FailureReason.START_BLOCKED, false)
                : new DroneNavigator.Plan.Pending(DroneNavigator.WaitReason.BUDGET);
    }

    private static void clearTraffic(Drone drone) {
        drone.yieldGoal = null;
        drone.bayYieldOwner = null;
        drone.yieldTo = null;
        drone.round = null;
        drone.cornered = false;
    }

    private static boolean constrained(Drone drone) {
        return drone.state == DroneState.PREFLIGHT || drone.state == DroneState.DOCKING;
    }

    /** Admit a new mechanism only after an airborne returner's intersecting approach has cleared it. */
    private boolean deferLaunchForReturn(Fleet fleet, Drone launcher, Bay bay) {
        List<BlockRegion> regions = DroneBayTravel.clearanceRegions(bay.site);
        if (regions.isEmpty()) {
            return false;
        }
        for (Drone other : fleet.drones.values()) {
            if (other == launcher || !other.state.homebound() || !other.state.flying() || constrained(other)
                    || other.tethered || other.carrierBlocked || other.battery <= 0 || other.health <= 0
                    || other.paused && other.state != DroneState.EMERGENCY_RECALL
                            && other.state != DroneState.DAMAGED) {
                continue;
            }
            Bay home = fleet.bays.get(other.bay);
            if (home == null || home.fault == DroneFaultCode.BAY_DAMAGED || home.fault == DroneFaultCode.NO_POWER) {
                continue;
            }
            DroneAirframeBounds body = DroneAirframeBounds.of(other.cls.grade(), other.state == DroneState.DAMAGED);
            for (BlockRegion region : regions) {
                ModelPoint from = other.pose;
                boolean conflict = DroneTraffic.intersects(from, from, body, region);
                if (other.route == null || other.routeIndex >= other.route.size()) {
                    conflict |= DroneTraffic.intersects(from, home.site.mouthPosition(), body, region);
                } else {
                    // Reuse the bounded route; admission never starts a second path search.
                    for (int index = other.routeIndex; !conflict && index < other.route.size(); index++) {
                        ModelPoint to = index + 1 == other.route.size() ? home.site.mouthPosition()
                                : other.route.get(index).centreInModel();
                        conflict = DroneTraffic.intersects(from, to, body, region);
                        from = to;
                    }
                }
                if (conflict) {
                    clearPlanning(launcher);
                    launcher.navigation = DroneNavigationStatus.WAITING_TRAFFIC;
                    launcher.obstruction = other.pose;
                    launcher.waitStarted = -1;
                    launcher.fault = null;
                    fleet.dirty = true;
                    return true;
                }
            }
        }
        return false;
    }

    private static List<BlockRegion> activeBayRegions(Fleet fleet) {
        List<BlockRegion> regions = new ArrayList<>();
        for (Drone owner : fleet.drones.values()) {
            if (constrained(owner)) {
                regions.addAll(DroneBayTravel.clearanceRegions(fleet.bays.get(owner.bay).site));
            }
        }
        return regions;
    }

    private static Drone bayBlocker(Fleet fleet, Drone owner, DroneBaySite bay) {
        for (Drone other : fleet.drones.values()) {
            if (other == owner || other.state == DroneState.DESTROYED) {
                continue;
            }
            Motion moved = fleet.movements.getOrDefault(other.id, new Motion(other.pose, other.pose));
            DroneAirframeBounds body = DroneAirframeBounds.of(other.cls.grade(), other.state == DroneState.DAMAGED);
            for (BlockRegion region : DroneBayTravel.clearanceRegions(bay)) {
                if (DroneTraffic.intersects(moved.from, moved.to, body, region)) {
                    return other;
                }
            }
        }
        return null;
    }

    /** A constrained mechanism cannot sidestep. Free flight clears its complete volume regardless of slot order. */
    private void requestBayYield(Fleet fleet, Drone drone, Drone owner, TickStamp now) {
        if (DroneBayTravel.clearanceRegions(fleet.bays.get(owner.bay).site).isEmpty()
                || drone.paused && drone.state != DroneState.EMERGENCY_RECALL && drone.state != DroneState.DAMAGED
                || drone.state != DroneState.TRANSIT
                && (!drone.state.homebound() || constrained(drone) || drone.tethered)) {
            return;
        }
        List<BlockRegion> regions = activeBayRegions(fleet);
        DroneAirframeBounds body = DroneAirframeBounds.of(drone.cls.grade(), drone.state == DroneState.DAMAGED);
        if (drone.bayYieldOwner != null && drone.yieldGoal != null
                && DroneTraffic.clearExit(drone.pose, drone.yieldGoal, body, regions)
                && trafficBlocker(fleet, drone, drone.yieldGoal) == null) {
            return;
        }
        drone.bayYieldOwner = owner.id;
        drone.yieldGoal = null;
        drone.yieldTo = null;
        drone.obstruction = owner.pose;
        for (ModelPoint hold : DroneTraffic.exits(drone.pose, body, regions)) {
            if (trafficBlocker(fleet, drone, hold) == null
                    && navigator.sweep(fleet.ship, drone.pose, hold,
                            DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now)
                            == DroneNavigator.Clearance.CLEAR) {
                drone.yieldGoal = hold;
                cancelSearch(drone);
                break;
            }
        }
    }

    private boolean yieldTraffic(Fleet fleet, Drone drone, TickStamp now) {
        if (drone.bayYieldOwner != null) {
            Drone owner = fleet.drones.get(drone.bayYieldOwner);
            if (owner == null || !constrained(owner)) {
                drone.bayYieldOwner = null;
                drone.yieldGoal = null;
                drone.route = null;
                drone.waitStarted = -1;
                drone.replans++;
                return false;
            }
            requestBayYield(fleet, drone, owner, now);
            if (drone.yieldGoal == null || drone.yieldGoal.equals(drone.pose)) {
                if (drone.yieldGoal != null && bypassBayHold(fleet, drone, now)) {
                    return false;
                }
                if (drone.yieldGoal != null && now.tick() - owner.lastBayProgressTick <= 1) {
                    // This checked hold is waiting for real mechanism work, not an idle reservation.
                    drone.waitStarted = -1;
                }
                waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
                return true;
            }
        }
        if (drone.yieldGoal == null) {
            return false;
        }
        ModelPoint goal = drone.yieldGoal;
        DroneNavigator.Clearance safe = navigator.sweep(fleet.ship, drone.pose, goal,
                DroneEnvelope.of(drone.cls.grade(), drone.state == DroneState.DAMAGED), now);
        if (safe == DroneNavigator.Clearance.BLOCKED) {
            drone.yieldGoal = null;
            drone.yieldTo = null;
            drone.route = null;
            drone.replans++;
            waiting(fleet, drone, DroneNavigationStatus.REPLANNING, now);
            return true;
        }
        if (safe != DroneNavigator.Clearance.CLEAR) {
            waiting(fleet, drone, safe == DroneNavigator.Clearance.UNKNOWN
                    ? DroneNavigationStatus.WAITING_AIRSPACE : DroneNavigationStatus.WAITING_BUDGET, now);
            return true;
        }
        Drone movingBlocker = drone.bayYieldOwner == null ? trafficBlocker(fleet, drone, goal) : null;
        Drone owner = drone.yieldTo == null ? null : fleet.drones.get(drone.yieldTo);
        if (movingBlocker != null && owner != null) {
            // A peer has entered this hold or the way there. Take a free one if there is any; else it makes room.
            drone.yieldTo = null;
            drone.yieldGoal = null;
            makeRoom(fleet, drone, owner, now);
            if (drone.yieldGoal == null) {
                waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
                return true;
            }
            goal = drone.yieldGoal;
        } else if (movingBlocker != null) {
            // A peer can enter a once-clear ordinary hold. Replan through the usual priority and escape checks.
            drone.yieldGoal = null;
            drone.route = null;
            cancelSearch(drone);
            drone.replans++;
            drone.obstruction = movingBlocker.pose;
            waiting(fleet, drone, DroneNavigationStatus.WAITING_TRAFFIC, now);
            return true;
        }
        var delta = goal.minus(drone.pose);
        double distance = delta.length();
        ModelPoint step = distance <= .08 ? goal : drone.pose.plus(delta.scaled(.08 / distance));
        if (reserveMovement(fleet, drone, step, now, drone.bayYieldOwner != null)) {
            drone.pose = step;
            progressed(drone);
            drone.navigation = DroneNavigationStatus.WAITING_TRAFFIC;
            if (distance <= .08) {
                drone.yieldTo = null;
                if (drone.bayYieldOwner == null) {
                    drone.yieldGoal = null;
                    drone.route = null;
                    drone.replans++;
                    if (owner != null && steers(owner) && within(step, step, bounds(drone),
                            legs(fleet, owner, Double.MAX_VALUE))) {
                        makeRoom(fleet, drone, owner, now);
                    }
                }
            }
        }
        return true;
    }

    /** Reuse the bounded navigator after a checked escape instead of spending a whole pump cycle hovering. */
    private boolean bypassBayHold(Fleet fleet, Drone drone, TickStamp now) {
        if (activeBayRegions(fleet).size() > DroneNavigator.MAX_RESERVED_REGIONS) {
            return false;
        }
        lookedAgain(fleet, drone, now);
        Bay home = fleet.bays.get(drone.bay);
        boolean homebound = drone.state.homebound();
        DroneNavigator.Request request = homebound ? new DroneNavigator.Request(fleet.ship,
                drone.pose.containingCell(), home.site.mouth(), drone.cls.grade(), true,
                drone.state == DroneState.DAMAGED).arrivingAt(home.site.mouthPosition())
                : new DroneNavigator.Request(fleet.ship, drone.pose.containingCell(), drone.assignment.cell,
                        drone.cls.grade(), false);
        DroneNavigator.Plan result = planRound(drone, request, now);
        if (result instanceof DroneNavigator.Plan.Found found) {
            drone.setRoute(found.path());
            if (homebound) {
                drone.verifiedReturnTicks = flightEstimate(drone.cls, found.path());
            }
            drone.bayYieldOwner = null;
            drone.yieldGoal = null;
            drone.round = null;
            drone.waitStarted = -1;
            drone.trafficWaitStarted = -1;
            cancelSearch(drone);
            routeReady(drone);
            return true;
        }
        if (result instanceof DroneNavigator.Plan.Unreachable) {
            // This reservation can disappear after its real mechanism finishes; it is not a failed home route.
            cancelSearch(drone);
            drone.retryAt = now.tick() + NAVIGATION_RETRY_TICKS;
        }
        return false;
    }

    private void drain(Fleet fleet, Bay bay, Drone drone) {
        refreshRecoveryEstimate(fleet, bay, drone, lastTick);
        drone.battery = Math.max(0L, drone.battery - drone.cls.flightDrainPerTick());
        if (drone.battery == 0L) {
            adrift(fleet, drone);
            return;
        }
        if ((drone.state.homebound() && !drone.paused) || drone.state == DroneState.DOCKING) {
            return;
        }
        long ticksHome = estimatedReturnTicks(fleet, bay, drone);
        long reserve = reserveCharge(fleet, drone);
        if (drone.battery <= ticksHome * drone.cls.flightDrainPerTick() + reserve) {
            stopWork(fleet, drone, RepairFaultCode.INTERRUPTED);
            drone.fault = DroneFaultCode.BATTERY_LOW;
            drone.paused = false;
            goHome(drone, DroneState.EMERGENCY_RECALL);
        }
    }

    private static long reserveCharge(Fleet fleet, Drone drone) {
        int percent = fleet.behavior.policy().reservePercent(fleet.behavior.reservePercent());
        return drone.cls.batteryCapacity() * percent / 100;
    }

    private boolean refreshRecoveryEstimate(Fleet fleet, Bay bay, Drone drone, TickStamp now) {
        var estimate = recoveryForecast(fleet, bay);
        if (estimate.isEmpty() || estimate.getAsInt() < 0) {
            return false;
        }
        drone.recoveryDelayTicks = dockedReady(drone, false) ? estimate.getAsInt()
                : Math.max(drone.recoveryDelayTicks, estimate.getAsInt());
        drone.recoveryEstimateTick = now.tick();
        return true;
    }

    private OptionalInt recoveryForecast(Fleet fleet, Bay bay) {
        List<DroneBaySite> sites = fleet.bays.values().stream().map(fitted -> fitted.site).toList();
        return doors.recoveryDelayTicks(fleet.ship, bay.site, sites);
    }

    private long recoveryDelay(Fleet fleet, Bay bay, Drone drone) {
        if (drone.state.docked()) {
            // Console reads may consult a fresh forecast, but never mutate a mission's validated budget.
            var fresh = recoveryForecast(fleet, bay);
            if (fresh.isPresent() && fresh.getAsInt() >= 0) {
                return fresh.getAsInt();
            }
        }
        if (drone.recoveryEstimateTick >= 0
                && lastTick.tick() - drone.recoveryEstimateTick <= MAX_NAVIGATION_WAIT_TICKS) {
            return drone.recoveryDelayTicks;
        }
        // Ordinary door commits briefly dirty shared topology. Preserve a validated bound during that grace,
        // then recall conservatively if no trustworthy pressure state returns; missing data never means zero.
        return drone.cls.batteryTicks();
    }

    private long estimatedReturnTicks(Fleet fleet, Bay bay, Drone drone) {
        BlockCell at = drone.cell();
        BlockCell mouth = bay.site.mouth();
        int distance = Math.abs(at.x() - mouth.x()) + Math.abs(at.y() - mouth.y()) + Math.abs(at.z() - mouth.z());
        long direct = (long) Math.ceil((distance * 1.5 + 4)
                / drone.cls.blocksPerTick(drone.state == DroneState.DAMAGED)) + tuning.clampTicks();
        long verified = drone.verifiedReturnTicks;
        if (drone.state == DroneState.DAMAGED) {
            verified *= 2;
        }
        if (drone.route != null && drone.state == DroneState.TRANSIT) {
            verified += flightEstimate(drone.cls,
                    drone.route.subList(Math.max(0, drone.routeIndex - 1), drone.route.size()));
        }
        return Math.max(direct, verified + tuning.clampTicks()) + DroneBayTravel.end(bay.site)
                + recoveryDelay(fleet, bay, drone);
    }

    private void adrift(Fleet fleet, Drone drone) {
        stopWork(fleet, drone, RepairFaultCode.INTERRUPTED);
        drone.fault = DroneFaultCode.ADRIFT;
        enter(drone, DroneState.DISABLED_ADRIFT);
        drone.route = null;
        fleet.dirty = true;
    }

    private static final double TETHER_REACH = 32;
    private static final double WINCH_STEP = 0.08;

    private Optional<DroneFaultCode> attachLine(Fleet fleet, Drone drone) {
        Bay bay = fleet.bays.get(drone.bay);
        ModelPoint mouth = bay.site.mouthPosition();
        if (!bay.powered) {
            return Optional.of(DroneFaultCode.NO_POWER);
        }
        if (drone.pose.minus(mouth).length() > TETHER_REACH
                || !navigator.clearSweep(fleet.ship, drone.pose, mouth, drone.cls.grade(), lastTick)) {
            return Optional.of(DroneFaultCode.UNREACHABLE);
        }
        drone.tethered = true;
        drone.paused = false;
        drone.fault = null;
        enter(drone, DroneState.RECOVERING);
        return Optional.empty();
    }

    private void tow(Fleet fleet, Bay bay, Drone drone, TickStamp now) {
        if (!power.draw(fleet.ship, bay.site, DroneServicingCost.WATTS, now)) {
            drone.fault = DroneFaultCode.NO_POWER;
            return;
        }
        ModelPoint mouth = bay.site.mouthPosition();
        if (!navigator.clearSweep(fleet.ship, drone.pose, mouth, drone.cls.grade(), now)) {
            drone.fault = DroneFaultCode.UNREACHABLE;
            return;
        }
        drone.fault = null;
        var delta = mouth.minus(drone.pose);
        double distance = delta.length();
        if (distance <= WINCH_STEP) {
            drone.pose = mouth;
            drone.setRoute(List.of(bay.site.mouth(), bay.site.dock()));
            enter(drone, DroneState.DOCKING);
        } else {
            drone.pose = drone.pose.plus(delta.scaled(WINCH_STEP / distance));
        }
    }

    private void goHome(Drone drone, DroneState state) {
        clearPlanning(drone);
        enter(drone, state);
        drone.route = null;
        drone.returnAttempts = 0;
        drone.retryAt = 0;
        drone.waitStarted = -1;
        clearTraffic(drone);
        drone.navigation = DroneNavigationStatus.RETURNING;
    }

    private void enter(Drone drone, DroneState state) {
        drone.state = state;
        drone.stateTicks = 0;
        if (state != DroneState.TRANSIT && !state.homebound()) {
            cancelSearch(drone);
            clearTraffic(drone);
        }
        if (state == DroneState.DOCKED_IDLE || state == DroneState.DOCKED_CHARGING || state == DroneState.CLAMPED) {
            drone.navigation = DroneNavigationStatus.IDLE;
            drone.waitStarted = -1;
            drone.verifiedReturnTicks = 0;
        }
        if (state != DroneState.VERIFYING && state != DroneState.RETRACT_TOOLS) {
            drone.inspected = null;
        }
    }

    // -----------------------------------------------------------------
    // resupply and scheduling
    // -----------------------------------------------------------------

    private void resupply(Fleet fleet) {
        if (fleet.demand.isEmpty()) {
            return;
        }
        int budget = tuning.cargoItemsPerTick();
        for (BlockTypeId type : List.copyOf(fleet.demand.keySet())) {
            int free = fleet.lockerCapacity - fleet.lockerTotal();
            if (free <= 0) {
                fleet.demand.clear();
                return;
            }
            int want = Math.min(Math.min(fleet.demand.get(type), budget), Math.min(free, 64));
            int got = Math.max(0, Math.min(want, cargo.withdraw(fleet.ship, type, want)));
            if (got > 0) {
                fleet.locker.merge(type, got, Integer::sum);
                itemsResupplied += got;
                budget -= got;
                fleet.persistDirty = true;
                fleet.dirty = true;
            }
            int left = fleet.demand.get(type) - got;
            if (left <= 0 || got < want) {
                fleet.demand.remove(type);
            } else {
                fleet.demand.put(type, left);
            }
            if (budget <= 0) {
                return;
            }
        }
    }

    private void schedule(Fleet fleet, TickStamp now) {
        long version = board.taskVersion(fleet.ship);
        boolean due = fleet.dirty || version != fleet.seenVersion
                || now.tick() - fleet.lastEvaluated >= tuning.evaluateIntervalTicks();
        if (!due) {
            return;
        }
        fleet.dirty = false;
        fleet.seenVersion = version;
        fleet.lastEvaluated = now.tick();
        fleet.cooldown.values().removeIf(until -> until <= now.tick());
        fleet.routeCooldown.values().removeIf(until -> until <= now.tick());
        List<Ranked> open = openTasks(fleet);
        if (open.isEmpty()) {
            for (Drone drone : fleet.drones.values()) {
                if (dockedReady(drone, false) && drone.battery >= drone.cls.batteryCapacity()
                        && drone.assignment == null && drone.manualTask == null && drone.plannedTask == null
                        && drone.fault == DroneFaultCode.BATTERY_LOW) {
                    // A past admission refusal is stale once this full dock has no currently available work.
                    drone.fault = null;
                }
            }
        }
        Set<DroneId> attempted = new HashSet<>();
        for (Drone drone : fleet.drones.values()) {
            if (drone.manualTask == null) {
                continue;
            }
            RepairTaskId wantedId = drone.manualTask;
            Optional<Ranked> wanted = open.stream().filter(r -> r.task.id().equals(wantedId)).findFirst();
            if (wanted.isEmpty()) {
                clearPlanning(drone);
                drone.manualTask = null;
                drone.fault = DroneFaultCode.TASK_UNAVAILABLE;
                continue;
            }
            attempted.add(drone.id);
            Outcome outcome = dispatch(fleet, drone, wanted.get(), now, true);
            if (outcome == Outcome.PENDING) {
                // Reserve the crew’s order while its route or cargo is pending. Other bays can still work.
                open.remove(wanted.get());
                fleet.dirty = true;
                continue;
            }
            if (outcome == Outcome.FAILED) {
                drone.manualTask = null;
            } else {
                open.remove(wanted.get());
            }
        }
        if (!fleet.behavior.auto()) {
            return;
        }
        for (Drone drone : fleet.drones.values()) {
            if (drone.wantsService && dockedReady(drone, false) && !drone.paused) {
                startService(fleet, drone);
            }
        }
        if (open.isEmpty()) {
            return;
        }
        DroneBehavior behavior = fleet.behavior;
        // Each pending automatic order owns one candidate, so later bays can plan different tasks concurrently.
        for (Drone drone : fleet.drones.values()) {
            if (drone.plannedTask == null || attempted.contains(drone.id)) {
                continue;
            }
            Optional<Ranked> wanted = open.stream().filter(r -> r.task.id().equals(drone.plannedTask)).findFirst();
            if (wanted.isEmpty() || drone.paused || drone.assignment != null
                    || drone.carrierBlocked || !dockedReady(drone, true) && drone.state != DroneState.HOLDING) {
                clearPlanning(drone);
                continue;
            }
            Ranked ranked = wanted.orElseThrow();
            if (!behavior.serves(ranked.tier) || ranked.tier.weight() < behavior.launchWeight()
                    && open.size() < behavior.backlog()
                    || !behavior.policy().permits(ranked.tier, threat.hostileEvidence(fleet.ship, now))) {
                clearPlanning(drone);
                continue;
            }
            attempted.add(drone.id);
            Outcome outcome = dispatch(fleet, drone, wanted.get(), now, false);
            if (outcome != Outcome.FAILED) {
                open.remove(wanted.get());
            }
            if (outcome == Outcome.PENDING) {
                fleet.dirty = true;
            }
        }
        boolean backlog = open.size() >= behavior.backlog();
        Boolean hostile = null;
        for (Ranked ranked : open) {
            if (!behavior.serves(ranked.tier)) {
                continue;
            }
            if (ranked.tier.weight() < behavior.launchWeight() && !backlog) {
                continue;
            }
            if (hostile == null) {
                hostile = threat.hostileEvidence(fleet.ship, now);
            }
            if (!behavior.policy().permits(ranked.tier, hostile)) {
                continue;
            }
            for (Drone drone : candidates(fleet, ranked.task)) {
                if (!attempted.add(drone.id)) {
                    continue;
                }
                Outcome outcome = dispatch(fleet, drone, ranked, now, false);
                if (outcome == Outcome.PENDING) {
                    fleet.dirty = true;
                    break;
                }
                if (outcome == Outcome.DISPATCHED) {
                    fleet.cooldown.remove(ranked.task.id());
                    break;
                }
            }
        }
    }

    private List<Ranked> openTasks(Fleet fleet) {
        List<Ranked> open = new ArrayList<>();
        for (RepairTask task : board.tasks(fleet.handle)) {
            if (fleet.assigned.contains(task.id()) || fleet.cooldown.containsKey(task.id())) {
                continue;
            }
            open.add(new Ranked(task, tiers.tierOf(task)));
        }
        open.sort(Comparator.comparingInt((Ranked r) -> r.tier.rank()).thenComparingLong(r -> r.task.id().value()));
        return open;
    }

    private List<Drone> candidates(Fleet fleet, RepairTask task) {
        List<Drone> eligible = new ArrayList<>();
        for (Drone drone : fleet.drones.values()) {
            if (drone.paused || drone.carrierBlocked || drone.manualTask != null || drone.plannedTask != null
                    || lastTick.tick() < drone.bayRetryAt
                    || fleet.routeCooldown.containsKey(new Attempt(drone.id, task.id()))
                    || !RepairMaterialCatalog.mayRepair(drone.cls.grade(), task.recipe().grade())) {
                continue;
            }
            boolean holding = drone.state == DroneState.HOLDING && drone.assignment == null && !drone.wantsService
                    && drone.holds(task.recipe().materials());
            if (!holding && !dockedReady(drone, true)) {
                continue;
            }
            eligible.add(drone);
        }
        BlockCell target = cellOf(task.target());
        eligible.sort((a, b) -> {
            int compared = compareCandidates(a, b);
            if (compared != 0) {
                return compared;
            }
            double aDistance = a.pose.minus(target.centreInModel()).length();
            double bDistance = b.pose.minus(target.centreInModel()).length();
            int distance = Double.compare(aDistance, bDistance);
            if (distance != 0) {
                return distance;
            }
            int size = Math.max(1, fleet.drones.size());
            return Integer.compare(Math.floorMod(a.id.slot() - fleet.cursor, size),
                    Math.floorMod(b.id.slot() - fleet.cursor, size));
        });
        return eligible;
    }

    private static int compareCandidates(Drone a, Drone b) {
        boolean aOut = a.state == DroneState.HOLDING;
        boolean bOut = b.state == DroneState.HOLDING;
        if (aOut != bOut) {
            return aOut ? -1 : 1;
        }
        int rankA = RepairMaterialCatalog.rank(a.cls.grade());
        int rankB = RepairMaterialCatalog.rank(b.cls.grade());
        if (rankA != rankB) {
            return Integer.compare(rankA, rankB);
        }
        long chargeA = a.battery * b.cls.batteryCapacity();
        long chargeB = b.battery * a.cls.batteryCapacity();
        if (chargeA != chargeB) {
            return Long.compare(chargeB, chargeA);
        }
        return 0;
    }

    private static boolean dockedReady(Drone drone, boolean forLaunch) {
        if (drone.state != DroneState.DOCKED_IDLE && drone.state != DroneState.DOCKED_CHARGING) {
            return false;
        }
        return !forLaunch || (!drone.wantsService && drone.health * 2 >= drone.cls.maxHealth());
    }

    private Outcome dispatch(Fleet fleet, Drone drone, Ranked ranked, TickStamp now, boolean manual) {
        RepairTask task = ranked.task;
        Bay bay = fleet.bays.get(drone.bay);
        boolean docked = drone.state.docked();
        if (docked && deferLaunchForReturn(fleet, drone, bay)) {
            // Keep a crew order pending; AUTO may give this unclaimed task to a disjoint bay instead.
            return manual ? Outcome.PENDING : Outcome.FAILED;
        }
        if (!task.id().equals(drone.plannedTask)) {
            clearPlanning(drone);
            drone.plannedTask = task.id();
            drone.waitStarted = -1;
            drone.retryAt = 0;
            drone.limitRetries = 0;
            drone.navigation = DroneNavigationStatus.PLANNING;
        }
        if (now.tick() < drone.retryAt) {
            return Outcome.PENDING;
        }
        if (docked && !power.draw(fleet.ship, bay.site, DronePowerPort.STANDBY_WATTS, now)) {
            drone.fault = DroneFaultCode.NO_POWER;
            clearPlanning(drone);
            fleet.dirty = true;
            return Outcome.FAILED;
        }
        BlockCell target = cellOf(task.target());
        DroneNavigator.Request outbound;
        if (docked) {
            DroneNavigator.Departure departure = launchDeparture(fleet, bay, drone, target, now);
            if (departure.clearance() == DroneNavigator.Clearance.BLOCKED) {
                return dispatchDenied(fleet, drone, task,
                        new DroneNavigator.Plan.Unreachable(DroneNavigator.FailureReason.START_BLOCKED, false), now);
            }
            if (departure.cell().isEmpty()) {
                return waiting(fleet, drone, DroneNavigationStatus.WAITING_AIRSPACE, now)
                        ? Outcome.PENDING : Outcome.FAILED;
            }
            outbound = new DroneNavigator.Request(fleet.ship, departure.cell().orElseThrow(), target,
                    drone.cls.grade(), false);
        } else {
            outbound = new DroneNavigator.Request(fleet.ship, departure(fleet, drone, now), target,
                    drone.cls.grade(), false);
        }
        BlockCell from = outbound.from();
        if (!from.equals(drone.plannedFrom)) {
            drone.plannedFrom = from;
            drone.plannedPath = null;
        }
        if (drone.plannedPath == null) {
            DroneNavigator.Plan plan = plan(drone, outbound, now);
            if (plan instanceof DroneNavigator.Plan.Pending pending) {
                return waiting(fleet, drone, status(pending.reason()), now) ? Outcome.PENDING : Outcome.FAILED;
            }
            if (plan instanceof DroneNavigator.Plan.Unreachable denied) {
                return dispatchDenied(fleet, drone, task, denied, now);
            }
            drone.plannedPath = ((DroneNavigator.Plan.Found) plan).path();
            cancelSearch(drone);
        }
        List<BlockCell> path = drone.plannedPath;
        long outboundTicks = docked ? launchFlightEstimate(drone.cls, bay.site, path)
                : flightEstimate(drone.cls, path);
        // A dock launch can reverse its verified route: work plans treat the restored target as solid.
        long homeTicks = outboundTicks;
        if (!docked) {
            BlockCell onStation = path.get(path.size() - 1);
            var returning = plan(drone, new DroneNavigator.Request(fleet.ship, onStation, bay.site.mouth(),
                    drone.cls.grade(), true).withBlockedCell(target).arrivingAt(bay.site.mouthPosition()), now);
            if (returning instanceof DroneNavigator.Plan.Pending pending) {
                return waiting(fleet, drone, status(pending.reason()), now) ? Outcome.PENDING : Outcome.FAILED;
            }
            if (returning instanceof DroneNavigator.Plan.Unreachable denied) {
                return dispatchDenied(fleet, drone, task, denied, now);
            }
            DroneNavigator.Plan.Found home = (DroneNavigator.Plan.Found) returning;
            homeTicks = flightEstimate(drone.cls, home.path());
            cancelSearch(drone);
        }
        if (!refreshRecoveryEstimate(fleet, bay, drone, now)) {
            drone.fault = DroneFaultCode.BAY_INTERLOCK;
            return waiting(fleet, drone, DroneNavigationStatus.WAITING_AIRSPACE, now)
                    ? Outcome.PENDING : Outcome.FAILED;
        }
        long workTicks = (long) drone.recoveryDelayTicks + tuning.scanTicks()
                + tuning.retractTicks() + task.recipe().requiredTicks()
                + tuning.clampTicks() + tuning.preflightTicks() + tuning.holdingTicks() + DroneBayTravel.end(bay.site);
        long need = (outboundTicks + homeTicks + workTicks) * drone.cls.flightDrainPerTick();
        long reserve = reserveCharge(fleet, drone);
        if (drone.battery - need < reserve) {
            drone.fault = DroneFaultCode.BATTERY_LOW;
            clearPlanning(drone);
            return Outcome.FAILED;
        }
        if (docked) {
            if (!load(fleet, drone, task)) {
                if (canResupply(fleet, drone, task.recipe().materials())
                        && awaitingCargo(fleet, drone, task.recipe().materials(), now)) {
                    drone.fault = null;
                    return Outcome.PENDING;
                }
                drone.fault = DroneFaultCode.MATERIAL_MISSING;
                clearPlanning(drone);
                if (!manual) {
                    fleet.cooldown.put(task.id(), now.tick() + tuning.materialCooldownTicks());
                }
                return Outcome.FAILED;
            }
            List<BlockCell> route = new ArrayList<>();
            route.add(bay.site.dock());
            route.addAll(path);
            drone.setRoute(route);
            drone.routeIndex = 1;
            enter(drone, DroneState.POWERING_UP);
            launches++;
        } else {
            if (!drone.holds(task.recipe().materials())) {
                drone.fault = DroneFaultCode.MATERIAL_MISSING;
                clearPlanning(drone);
                return Outcome.FAILED;
            }
            drone.setRoute(path);
            enter(drone, DroneState.TRANSIT);
        }
        drone.assignment = new Assignment(task.id(), task.target(), target, task.kind());
        drone.verifiedReturnTicks = homeTicks;
        clearPlanning(drone);
        drone.waitStarted = -1;
        drone.replans = 0;
        drone.limitRetries = 0;
        drone.manualTask = null;
        drone.fault = null;
        fleet.assigned.add(task.id());
        fleet.persistDirty = true;
        return Outcome.DISPATCHED;
    }

    private Outcome dispatchDenied(Fleet fleet, Drone drone, RepairTask task,
            DroneNavigator.Plan.Unreachable denied, TickStamp now) {
        cancelSearch(drone);
        drone.fault = navigationFault(denied.reason());
        drone.navigation = switch (denied.reason()) {
            case START_BLOCKED -> DroneNavigationStatus.START_BLOCKED;
            case NO_WORK_POSITION -> DroneNavigationStatus.NO_WORK_POSITION;
            case NO_ROUTE -> DroneNavigationStatus.NO_ROUTE;
            case SEARCH_LIMIT -> DroneNavigationStatus.SEARCH_LIMIT;
        };
        if (denied.reason() == DroneNavigator.FailureReason.SEARCH_LIMIT
                && ++drone.limitRetries < MAX_LIMIT_RETRIES) {
            drone.retryAt = now.tick() + NAVIGATION_RETRY_TICKS;
            drone.replans++;
            return waiting(fleet, drone, drone.navigation, now) ? Outcome.PENDING : Outcome.FAILED;
        }
        fleet.routeCooldown.put(new Attempt(drone.id, task.id()), now.tick() + tuning.unreachableCooldownTicks());
        clearPlanning(drone);
        return Outcome.FAILED;
    }

    /** Price the checked mouth-to-lattice connector in both directions of a reversible docked sortie. */
    private static long launchFlightEstimate(DroneClass cls, DroneBaySite bay, List<BlockCell> path) {
        long ticks = flightEstimate(cls, path);
        double connector = bay.mouthPosition().minus(path.get(0).centreInModel()).length();
        if (connector > 1e-8) {
            ticks += (long) Math.ceil(connector / cls.blocksPerTick(false)) + 2L * cls.rampTicks();
        }
        return ticks;
    }

    // The flight controller drops unused fractional steps at a waypoint, and brakes at corners.
    private static long flightEstimate(DroneClass cls, List<BlockCell> path) {
        long ticks = 2L * cls.rampTicks();
        for (int i = 1; i < path.size(); i++) {
            double distance = path.get(i).centreInModel().minus(path.get(i - 1).centreInModel()).length();
            ticks += (long) Math.ceil(distance / cls.blocksPerTick(false));
        }
        for (int i = 1; i + 1 < path.size(); i++) {
            BlockCell a = path.get(i - 1);
            BlockCell b = path.get(i);
            BlockCell c = path.get(i + 1);
            if (b.x() - a.x() != c.x() - b.x() || b.y() - a.y() != c.y() - b.y()
                    || b.z() - a.z() != c.z() - b.z()) {
                ticks += 2L * cls.rampTicks();
            }
        }
        return ticks;
    }

    /** Loads the first task's materials, all or nothing, then as many more ranked tasks' as fit. */
    private boolean load(Fleet fleet, Drone drone, RepairTask first) {
        if (!takeFromLocker(fleet, drone, first.recipe().materials())) {
            demand(fleet, first.recipe().materials());
            return false;
        }
        int loaded = 1;
        for (Ranked ranked : openTasks(fleet)) {
            if (loaded >= tuning.maxLoadoutTasks()) {
                break;
            }
            if (ranked.task.id().equals(first.id())
                    || !RepairMaterialCatalog.mayRepair(drone.cls.grade(), ranked.task.recipe().grade())) {
                continue;
            }
            if (takeFromLocker(fleet, drone, ranked.task.recipe().materials())) {
                loaded++;
            }
        }
        return true;
    }

    private boolean canResupply(Fleet fleet, Drone drone, List<RepairMaterial> bill) {
        List<RepairMaterial> physical = cargo.observedCargo(fleet.ship);
        int neededSpace = 0;
        int load = drone.holdTotal();
        for (RepairMaterial item : bill) {
            load += item.count();
            int missing = Math.max(0, item.count() - fleet.locker.getOrDefault(item.type(), 0));
            if (missing > 0 && physical.stream().noneMatch(
                    stock -> stock.type().equals(item.type()) && stock.count() >= missing)) {
                return false;
            }
            neededSpace += missing;
        }
        return load <= drone.cls.holdCapacity() && neededSpace <= fleet.lockerCapacity - fleet.lockerTotal();
    }

    /** A cargo observation is not a successful withdrawal; only actual locker progress renews this wait. */
    private static boolean awaitingCargo(Fleet fleet, Drone drone, List<RepairMaterial> bill, TickStamp now) {
        int ready = 0;
        for (RepairMaterial item : bill) {
            ready += Math.min(item.count(), fleet.locker.getOrDefault(item.type(), 0));
        }
        if (drone.cargoWaitStarted < 0 || ready > drone.cargoReadyItems) {
            drone.cargoWaitStarted = now.tick();
            drone.cargoReadyItems = ready;
        }
        return now.tick() - drone.cargoWaitStarted < MAX_CARGO_WAIT_TICKS;
    }

    private static boolean takeFromLocker(Fleet fleet, Drone drone, List<RepairMaterial> materials) {
        int total = 0;
        for (RepairMaterial material : materials) {
            if (fleet.locker.getOrDefault(material.type(), 0) < material.count()) {
                return false;
            }
            total += material.count();
        }
        if (drone.holdTotal() + total > drone.cls.holdCapacity()) {
            return false;
        }
        for (RepairMaterial material : materials) {
            take(fleet.locker, material.type(), material.count());
            drone.hold.merge(material.type(), material.count(), Integer::sum);
        }
        return true;
    }

    private static void demand(Fleet fleet, List<RepairMaterial> materials) {
        for (RepairMaterial material : materials) {
            int shortfall = material.count() - fleet.locker.getOrDefault(material.type(), 0);
            if (shortfall > 0) {
                fleet.demand.merge(material.type(), shortfall, Math::max);
            }
        }
    }

    private static boolean reserveFromLocker(Fleet fleet, List<RepairMaterial> materials) {
        for (RepairMaterial material : materials) {
            if (fleet.locker.getOrDefault(material.type(), 0) < material.count()) {
                return false;
            }
        }
        for (RepairMaterial material : materials) {
            take(fleet.locker, material.type(), material.count());
        }
        return true;
    }

    /** Refunds ignore capacity: capacity bounds what cargo may move in, never what was already aboard. */
    private static void refundToLocker(Fleet fleet, List<RepairMaterial> materials) {
        for (RepairMaterial material : materials) {
            fleet.locker.merge(material.type(), material.count(), Integer::sum);
        }
    }

    private static void take(Map<BlockTypeId, Integer> stock, BlockTypeId type, int count) {
        int left = stock.getOrDefault(type, 0) - count;
        if (left < 0) {
            throw new IllegalStateException("over-take of " + type);
        }
        if (left == 0) {
            stock.remove(type);
        } else {
            stock.put(type, left);
        }
    }

    private static void unloadToLocker(Fleet fleet, Drone drone) {
        for (Map.Entry<BlockTypeId, Integer> entry : drone.hold.entrySet()) {
            fleet.locker.merge(entry.getKey(), entry.getValue(), Integer::sum);
        }
        drone.hold.clear();
    }

    private Optional<DroneFaultCode> startService(Fleet fleet, Drone drone) {
        int missing = drone.cls.maxHealth() - drone.health;
        if (missing <= 0) {
            drone.wantsService = false;
            return Optional.of(DroneFaultCode.NOTHING_TO_SERVICE);
        }
        DroneServicingCost cost = DroneServicingCost.restoring(missing);
        if (!reserveFromLocker(fleet, cost.materials())) {
            demand(fleet, cost.materials());
            drone.fault = DroneFaultCode.MATERIAL_MISSING;
            return Optional.of(DroneFaultCode.MATERIAL_MISSING);
        }
        drone.serviceBill = cost;
        drone.fault = null;
        enter(drone, DroneState.SERVICING);
        fleet.persistDirty = true;
        return Optional.empty();
    }

    // -----------------------------------------------------------------
    // interruption, damage and Fleet Battle
    // -----------------------------------------------------------------

    private void abandon(Fleet fleet, Drone drone, DroneFaultCode fault, int cooldownTicks) {
        if (drone.assignment != null) {
            if (navigationFault(fault)) {
                fleet.routeCooldown.put(new Attempt(drone.id, drone.assignment.task), lastTick.tick() + cooldownTicks);
            } else {
                fleet.cooldown.put(drone.assignment.task, lastTick.tick() + cooldownTicks);
            }
        }
        release(fleet, drone);
        drone.fault = fault;
    }

    private void release(Fleet fleet, Drone drone) {
        clearPlanning(drone);
        if (drone.assignment != null) {
            fleet.assigned.remove(drone.assignment.task);
            drone.assignment = null;
            fleet.dirty = true;
        }
    }

    /** Stops a drone's action (RepairSystem refunds its escrow to the hold) and releases its task. */
    private void stopWork(Fleet fleet, Drone drone, RepairFaultCode fault) {
        if (drone.action != null) {
            RepairActionKey action = drone.action;
            drone.action = null;
            board.interruptActor(drone.id.actor(), fault);
            refundEscrow(action);
        }
        release(fleet, drone);
    }

    /** Brings a drone that has not left its cradle back to docked, its hold back in the locker. */
    private void abortLaunch(Fleet fleet, Drone drone) {
        Bay bay = fleet.bays.get(drone.bay);
        drone.bayWaitStarted = -1;
        release(fleet, drone);
        if (!drone.pose.equals(bay.site.dockPosition())) {
            // Reverse the physical cycle from its measured height without crossing a closed hatch.
            drone.route = null;
            enter(drone, DroneState.DOCKING);
            return;
        }
        unloadToLocker(fleet, drone);
        drone.pose = bay.site.dockPosition();
        drone.route = null;
        doors.close(fleet.ship, bay.site);
        enter(drone, DroneState.DOCKED_CHARGING);
    }

    private void recall(Fleet fleet, Drone drone, RepairFaultCode fault) {
        clearPlanning(drone);
        clearTraffic(drone);
        switch (drone.state) {
            case POWERING_UP, PREFLIGHT -> abortLaunch(fleet, drone);
            case SERVICING -> {
                refundToLocker(fleet, drone.serviceBill.materials());
                drone.serviceBill = null;
                enter(drone, DroneState.DOCKED_CHARGING);
            }
            case TRANSIT, SCANNING, REPAIRING, VERIFYING, RETRACT_TOOLS, HOLDING, RESUPPLY_RETURN, RETURN_APPROACH -> {
                stopWork(fleet, drone, fault);
                goHome(drone, DroneState.EMERGENCY_RECALL);
            }
            case DAMAGED, EMERGENCY_RECALL -> stopWork(fleet, drone, fault);
            case RECOVERING -> {
                if (fleet.locked) {
                    drone.tethered = false;
                    adrift(fleet, drone);
                }
            }
            default -> {
            }
        }
        drone.manualTask = null;
        fleet.persistDirty = true;
    }

    private void lockdown(Fleet fleet) {
        fleet.locked = true;
        for (Drone drone : fleet.drones.values()) {
            recall(fleet, drone, RepairFaultCode.DRONE_FLEET_BATTLE_DISABLED);
            if (drone.state != DroneState.DESTROYED) {
                drone.fault = DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED;
            }
        }
        for (Bay bay : fleet.bays.values()) {
            if (bay.order != null) {
                refundToLocker(fleet, DroneFabricationRecipe.of(bay.order).materials());
                bay.order = null;
                bay.orderTicks = 0;
            }
            bay.fault = DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED;
        }
        fleet.demand.clear();
        fleet.dirty = true;
        fleet.persistDirty = true;
    }

    @Override
    public void onShipSided(ShipKey ship) {
        Fleet fleet = fleets.get(ship);
        if (fleet != null && !fleet.locked) {
            lockdown(fleet);
        }
    }

    @Override
    public void onSidesCleared(Set<ShipKey> released) {
        for (ShipKey ship : released) {
            Fleet fleet = fleets.get(ship);
            if (fleet != null) {
                fleet.dirty = true;
            }
        }
    }

    /**
     * Damages one drone (weapon fire, explosion or collision in its ship's frame). Below 50% it goes home for
     * servicing after its work; below 15% it stops work and limps home at half speed; at 0 it is destroyed.
     *
     * @param id the drone
     * @param amount hull points, positive
     */
    public void damage(DroneId id, int amount) {
        if (amount < 1) {
            throw new IllegalArgumentException("damage must be positive");
        }
        Drone drone = drones.get(id);
        if (drone == null || drone.state == DroneState.DESTROYED) {
            return;
        }
        Fleet fleet = fleets.get(id.ship());
        drone.health = Math.max(0, drone.health - amount);
        fleet.persistDirty = true;
        if (drone.health == 0) {
            destroy(fleet, drone);
            return;
        }
        int max = drone.cls.maxHealth();
        if (drone.health * 2 < max) {
            drone.wantsService = true;
        }
        if (drone.health * 100 < max * 15 && drone.state.away() && drone.state != DroneState.DISABLED_ADRIFT
                && drone.state != DroneState.DAMAGED && drone.state != DroneState.DOCKING && !drone.tethered) {
            stopWork(fleet, drone, RepairFaultCode.INTERRUPTED);
            drone.fault = DroneFaultCode.NEEDS_SERVICE;
            goHome(drone, DroneState.DAMAGED);
        }
    }

    private void destroy(Fleet fleet, Drone drone) {
        boolean docked = drone.state.docked();
        if (drone.state == DroneState.SERVICING && drone.serviceBill != null) {
            refundToLocker(fleet, drone.serviceBill.materials());
            drone.serviceBill = null;
        }
        stopWork(fleet, drone, RepairFaultCode.INTERRUPTED);
        drone.manualTask = null;
        if (docked) {
            unloadToLocker(fleet, drone);
        } else {
            itemsLost += drone.holdTotal();
            drone.hold.clear();
        }
        drone.tethered = false;
        drone.health = 0;
        drone.battery = 0;
        drone.route = null;
        drone.paused = false;
        drone.wantsService = false;
        drone.fault = DroneFaultCode.DESTROYED;
        enter(drone, DroneState.DESTROYED);
        destroyedCount++;
        fleet.dirty = true;
    }

    /** Binds player weapon hits to the same operator claims and match-side policy as hull damage. */
    public void protectDirectHits(ProtectionPolicy protection, BiPredicate<ShipKey, UUID> friendly) {
        friendlyShooter = Objects.requireNonNull(friendly, "friendly");
        directHitProtection = Objects.requireNonNull(protection, "protection");
    }

    /** Binds an entity to a specific carrier incarnation. A retired or superseded projection cannot apply a hit. */
    public DroneWeaponTarget weaponTarget(ShipHandle carrier, DroneId id) {
        return new DroneWeaponTarget() {
            @Override
            public int exposedHealth(Optional<UUID> player, DamageProvenance source, WorldPoint impact) {
                Drone target = authorized(player, source, impact, 1);
                return target == null ? 0 : target.health;
            }

            @Override
            public boolean strike(Optional<UUID> player, DamageProvenance source, WorldPoint impact, int points) {
                if (points <= 0 || authorized(player, source, impact, points) == null) {
                    return false;
                }
                damage(id, points);
                return true;
            }

            private Drone authorized(Optional<UUID> player, DamageProvenance source, WorldPoint impact, int points) {
                Drone drone = drones.get(id);
                Fleet fleet = fleets.get(id.ship());
                if (drone == null || fleet == null || !carrier.equals(fleet.handle) || !drone.state.away()
                        || source.sourceShip().filter(carrier.ship()::equals).isPresent()
                        || (source.sourceShip().isEmpty() && player.isEmpty())) {
                    return null;
                }
                if (player.isPresent() && (!ActorKeys.fromUuid(player.get()).equals(source.actor())
                        || friendlyShooter.test(carrier.ship(), player.get()))) {
                    return null;
                }
                // Personal weapons nominate only their player. A boarder cannot borrow another side's identity.
                int energy = Math.min(points, MaterialProfile.MAX_ENERGY);
                var probe = new DamageHit(carrier, 1, impact, Optional.empty(), energy, 0, 0, DamageKind.RAY,
                        0, 1, "repair_drone:direct", Math.max(1, lastTick.tick()),
                        Optional.of(source));
                return directHitProtection.evaluate(probe).allowed() ? drone : null;
            }
        };
    }

    /** Commits one point of heat damage to each drone actually occupying a cell of machinery-damaging fire. */
    public void commitHeatDamage(ShipKey ship, java.util.function.Predicate<BlockCell> burning) {
        Fleet fleet = fleets.get(ship);
        if (fleet == null || fleet.handle == null) {
            return;
        }
        for (Drone drone : fleet.drones.values()) {
            if (drone.state != DroneState.DESTROYED && burning.test(drone.cell())) {
                damage(drone.id, 1);
            }
        }
    }

    /** Damages drones caught near a committed hull hit (bounded: the plan's cells times at most eight drones). */
    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        if (plan.kind() == DamageKind.CONTACT) {
            return;
        }
        Fleet fleet = fleets.get(plan.ship().ship());
        if (fleet == null || plan.dirtyCells().isEmpty() || tuning.blastDamagePerCell() == 0) {
            return;
        }
        double radius = tuning.blastRadius();
        for (Drone drone : List.copyOf(fleet.drones.values())) {
            if (drone.state == DroneState.DESTROYED) {
                continue;
            }
            int hits = 0;
            for (BlockCell cell : plan.dirtyCells()) {
                ModelPoint centre = cell.centreInModel();
                double dx = centre.x() - drone.pose.x();
                double dy = centre.y() - drone.pose.y();
                double dz = centre.z() - drone.pose.z();
                if (dx * dx + dy * dy + dz * dz <= radius * radius) {
                    hits++;
                }
            }
            if (hits > 0) {
                damage(drone.id, hits * tuning.blastDamagePerCell());
            }
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        ShipKey ship = transition.after().ship();
        Fleet fleet = fleets.get(ship);
        if (transition.to() == ShipLifecycleState.ACTIVE) {
            handles.put(ship, transition.after());
            if (fleet != null) {
                fleet.handle = transition.after();
                fleet.dirty = true;
            }
            return;
        }
        handles.remove(ship);
        navigator.forget(ship);
        if (fleet == null) {
            return;
        }
        for (Drone drone : fleet.drones.values()) {
            clearPlanning(drone);
            drone.route = null;
            clearTraffic(drone);
            drone.waitStarted = -1;
            if (drone.action != null) {
                stopWork(fleet, drone, RepairFaultCode.SHIP_UNAVAILABLE);
                enter(drone, DroneState.HOLDING);
            }
        }
        fleet.handle = null;
        if (transition.to() == ShipLifecycleState.RETIRED) {
            for (DroneId id : fleet.drones.keySet()) {
                drones.remove(id);
            }
            fleets.remove(ship);
            retired.add(ship);
        }
    }

    // -----------------------------------------------------------------
    // commands
    // -----------------------------------------------------------------

    /**
     * Applies one admitted DRONES tab order against authoritative state.
     *
     * @param ship the ship whose console sent it
     * @param command the order
     * @return empty when taken, otherwise why not
     */
    public Optional<DroneFaultCode> command(ShipKey ship, DroneCommand command) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(command, "command");
        Fleet fleet = fleets.get(ship);
        if (fleet == null || fleet.handle == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        if (lock.locked(ship)) {
            if (!fleet.locked) {
                lockdown(fleet);
            }
            return Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED);
        }
        fleet.dirty = true;
        fleet.persistDirty = true;
        if (command instanceof DroneCommand.SetAuto auto) {
            fleet.behavior = fleet.behavior.withAuto(auto.on());
            if (!auto.on()) {
                invalidateAutoPlans(fleet);
            }
            return Optional.empty();
        }
        if (command instanceof DroneCommand.SetPriority priority) {
            return setPriority(fleet, priority.tierMask());
        }
        if (command instanceof DroneCommand.SetBehavior set) {
            return setBehavior(fleet, set);
        }
        if (command instanceof DroneCommand.Launch launch) {
            return launch(fleet, launch.drone());
        }
        if (command instanceof DroneCommand.AssignTask assign) {
            return assign(fleet, assign.drone(), assign.task());
        }
        if (command instanceof DroneCommand.Recall recall) {
            return recallOne(fleet, recall.drone());
        }
        if (command instanceof DroneCommand.RecallAll) {
            for (Drone drone : fleet.drones.values()) {
                if (drone.state.away() || drone.state == DroneState.POWERING_UP
                        || drone.state == DroneState.PREFLIGHT) {
                    recall(fleet, drone, RepairFaultCode.INTERRUPTED);
                }
            }
            return Optional.empty();
        }
        if (command instanceof DroneCommand.Pause pause) {
            return pause(fleet, pause.drone());
        }
        if (command instanceof DroneCommand.Resume resume) {
            return resume(fleet, resume.drone());
        }
        if (command instanceof DroneCommand.Fabricate fabricate) {
            return fabricate(fleet, fabricate.bay(), fabricate.grade());
        }
        if (command instanceof DroneCommand.CancelFabrication cancel) {
            return cancelFabrication(fleet, cancel.bay());
        }
        DroneCommand.Service service = (DroneCommand.Service) command;
        return serviceOrder(fleet, service.drone());
    }

    private Optional<DroneFaultCode> setPriority(Fleet fleet, int mask) {
        DroneBehavior b = fleet.behavior;
        if (!DroneBehavior.valid(mask, b.launchWeight(), b.backlog(), b.reservePercent())) {
            return Optional.of(DroneFaultCode.INVALID_SETTINGS);
        }
        fleet.behavior = b.withTierMask(mask);
        invalidateAutoPlans(fleet);
        return Optional.empty();
    }

    private Optional<DroneFaultCode> setBehavior(Fleet fleet, DroneCommand.SetBehavior set) {
        DroneBehavior b = fleet.behavior;
        if (!DroneBehavior.valid(b.tierMask(), set.launchWeight(), set.backlog(), set.reservePercent())) {
            return Optional.of(DroneFaultCode.INVALID_SETTINGS);
        }
        fleet.behavior = new DroneBehavior(b.auto(), set.policy(), b.tierMask(), set.launchWeight(), set.backlog(),
                set.reservePercent());
        invalidateAutoPlans(fleet);
        return Optional.empty();
    }

    private void invalidateAutoPlans(Fleet fleet) {
        for (Drone drone : fleet.drones.values()) {
            if (drone.assignment == null && drone.manualTask == null) {
                clearPlanning(drone);
                drone.navigation = DroneNavigationStatus.IDLE;
                drone.waitStarted = -1;
            }
        }
    }

    private Optional<DroneFaultCode> recallOne(Fleet fleet, DroneId id) {
        Drone drone = fleet.drones.get(id);
        if (drone == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        if (drone.state == DroneState.DISABLED_ADRIFT) {
            Optional<DroneFaultCode> refusal = attachLine(fleet, drone);
            refusal.ifPresent(reason -> drone.fault = reason);
            return refusal;
        }
        Optional<DroneFaultCode> unfit = unusable(drone);
        if (unfit.isPresent()) {
            return unfit;
        }
        if (drone.state.docked() && drone.state != DroneState.POWERING_UP && drone.state != DroneState.PREFLIGHT) {
            return Optional.of(DroneFaultCode.NOT_AWAY);
        }
        recall(fleet, drone, RepairFaultCode.INTERRUPTED);
        return Optional.empty();
    }

    private Optional<DroneFaultCode> pause(Fleet fleet, DroneId id) {
        Drone drone = fleet.drones.get(id);
        if (drone == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        Optional<DroneFaultCode> unfit = unusable(drone);
        if (unfit.isPresent()) {
            return unfit;
        }
        drone.paused = true;
        drone.manualTask = null;
        clearPlanning(drone);
        clearTraffic(drone);
        switch (drone.state) {
            case POWERING_UP, PREFLIGHT -> abortLaunch(fleet, drone);
            case SCANNING, REPAIRING, VERIFYING, RETRACT_TOOLS -> {
                stopWork(fleet, drone, RepairFaultCode.INTERRUPTED);
                enter(drone, DroneState.HOLDING);
            }
            case TRANSIT -> {
                release(fleet, drone);
                drone.route = null;
                enter(drone, DroneState.HOLDING);
            }
            default -> {
            }
        }
        drone.fault = DroneFaultCode.PAUSED;
        return Optional.empty();
    }

    private static Optional<DroneFaultCode> resume(Fleet fleet, DroneId id) {
        Drone drone = fleet.drones.get(id);
        if (drone == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        drone.paused = false;
        if (drone.fault == DroneFaultCode.PAUSED) {
            drone.fault = null;
        }
        if (drone.state == DroneState.HOLDING) {
            drone.stateTicks = 0;
        }
        return Optional.empty();
    }

    private Optional<DroneFaultCode> serviceOrder(Fleet fleet, DroneId id) {
        Drone drone = fleet.drones.get(id);
        if (drone == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        Optional<DroneFaultCode> unfit = unusable(drone);
        if (unfit.isPresent()) {
            return unfit;
        }
        if (!dockedReady(drone, false)) {
            return Optional.of(DroneFaultCode.NOT_DOCKED);
        }
        return startService(fleet, drone);
    }

    private static Optional<DroneFaultCode> unusable(Drone drone) {
        if (drone.state == DroneState.DESTROYED) {
            return Optional.of(DroneFaultCode.DESTROYED);
        }
        if (drone.state == DroneState.DISABLED_ADRIFT) {
            return Optional.of(DroneFaultCode.ADRIFT);
        }
        return Optional.empty();
    }

    private static Optional<DroneFaultCode> launchable(Drone drone, boolean allowHolding) {
        Optional<DroneFaultCode> unfit = unusable(drone);
        if (unfit.isPresent()) {
            return unfit;
        }
        if (drone.paused) {
            return Optional.of(DroneFaultCode.PAUSED);
        }
        if (allowHolding && drone.state == DroneState.HOLDING && drone.assignment == null) {
            return Optional.empty();
        }
        if (drone.state != DroneState.DOCKED_IDLE && drone.state != DroneState.DOCKED_CHARGING) {
            return Optional.of(DroneFaultCode.NOT_DOCKED);
        }
        if (!dockedReady(drone, true)) {
            return Optional.of(DroneFaultCode.NEEDS_SERVICE);
        }
        return Optional.empty();
    }

    private Optional<DroneFaultCode> launch(Fleet fleet, DroneId id) {
        Drone drone = fleet.drones.get(id);
        if (drone == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        Optional<DroneFaultCode> refusal = launchable(drone, false);
        if (refusal.isPresent()) {
            return refusal;
        }
        for (Ranked ranked : openTasks(fleet)) {
            if (RepairMaterialCatalog.mayRepair(drone.cls.grade(), ranked.task.recipe().grade())
                    && fleet.drones.values().stream().noneMatch(d -> ranked.task.id().equals(d.manualTask))) {
                return order(fleet, drone, ranked);
            }
        }
        return Optional.of(DroneFaultCode.TASK_UNAVAILABLE);
    }

    private Optional<DroneFaultCode> assign(Fleet fleet, DroneId id, RepairTaskId taskId) {
        Drone drone = fleet.drones.get(id);
        if (drone == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        Optional<DroneFaultCode> refusal = launchable(drone, true);
        if (refusal.isPresent()) {
            return refusal;
        }
        Optional<RepairTask> found = board.tasks(fleet.handle).stream()
                .filter(task -> task.id().equals(taskId)).findFirst();
        if (found.isEmpty()) {
            return Optional.of(DroneFaultCode.TASK_UNAVAILABLE);
        }
        RepairTask task = found.get();
        if (!RepairMaterialCatalog.mayRepair(drone.cls.grade(), task.recipe().grade())) {
            return Optional.of(DroneFaultCode.GRADE_TOO_LOW);
        }
        if (fleet.assigned.contains(taskId)
                || fleet.drones.values().stream().anyMatch(d -> d != drone && taskId.equals(d.manualTask))) {
            return Optional.of(DroneFaultCode.TASK_UNAVAILABLE);
        }
        fleet.cooldown.remove(taskId);
        fleet.routeCooldown.remove(new Attempt(drone.id, taskId));
        for (Drone other : fleet.drones.values()) {
            if (other != drone && taskId.equals(other.plannedTask)) {
                clearPlanning(other);
            }
        }
        return order(fleet, drone, new Ranked(task, tiers.tierOf(task)));
    }

    private Optional<DroneFaultCode> order(Fleet fleet, Drone drone, Ranked ranked) {
        Outcome outcome = dispatch(fleet, drone, ranked, lastTick, true);
        if (outcome == Outcome.FAILED) {
            return Optional.of(drone.fault == null ? DroneFaultCode.UNREACHABLE : drone.fault);
        }
        if (outcome == Outcome.PENDING) {
            drone.manualTask = ranked.task.id();
        }
        return Optional.empty();
    }

    private static Optional<DroneFaultCode> fabricate(Fleet fleet, DroneBayId id, ComponentGrade grade) {
        Bay bay = fleet.bays.get(id);
        if (bay == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        if (RepairMaterialCatalog.rank(grade) > RepairMaterialCatalog.rank(bay.site.largest())) {
            return Optional.of(DroneFaultCode.BAY_TOO_SMALL);
        }
        Drone occupant = fleet.drones.get(DroneId.of(fleet.ship, bay.slot));
        if (bay.order != null || (occupant != null && occupant.state != DroneState.DESTROYED)) {
            return Optional.of(DroneFaultCode.BAY_BUSY);
        }
        List<RepairMaterial> bill = DroneFabricationRecipe.of(grade).materials();
        if (!reserveFromLocker(fleet, bill)) {
            demand(fleet, bill);
            return Optional.of(DroneFaultCode.MATERIAL_MISSING);
        }
        bay.order = grade;
        bay.orderTicks = 0;
        bay.fault = null;
        return Optional.empty();
    }

    private static Optional<DroneFaultCode> cancelFabrication(Fleet fleet, DroneBayId id) {
        Bay bay = fleet.bays.get(id);
        if (bay == null) {
            return Optional.of(DroneFaultCode.UNKNOWN_DRONE);
        }
        if (bay.order == null) {
            return Optional.of(DroneFaultCode.TASK_UNAVAILABLE);
        }
        refundToLocker(fleet, DroneFabricationRecipe.of(bay.order).materials());
        bay.order = null;
        bay.orderTicks = 0;
        bay.fault = null;
        return Optional.empty();
    }

    // -----------------------------------------------------------------
    // RepairSystem hooks for DroneActorRoster and DroneRepairInventory
    // -----------------------------------------------------------------

    /** @return whether this server knows a drone */
    boolean knows(DroneId id) {
        return drones.containsKey(id);
    }

    /** Whether a drone may begin or continue an action on a task now: its own ship, unlocked, in grade, on station. */
    Optional<RepairFaultCode> validate(DroneId id, RepairActionKey action, RepairTask task) {
        Drone drone = drones.get(id);
        if (drone == null) {
            return Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
        }
        ShipKey ship = id.ship();
        if (!task.ship().ship().equals(ship)) {
            return Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
        }
        if (lock.locked(ship)) {
            return Optional.of(RepairFaultCode.DRONE_FLEET_BATTLE_DISABLED);
        }
        if (!RepairMaterialCatalog.mayRepair(drone.cls.grade(), task.recipe().grade())) {
            return Optional.of(RepairFaultCode.GRADE_TOO_LOW);
        }
        if (drone.state != DroneState.REPAIRING || !action.equals(drone.action) || drone.assignment == null
                || !drone.assignment.task.equals(task.id())) {
            return Optional.of(RepairFaultCode.INTERRUPTED);
        }
        BlockCell target = cellOf(task.target());
        ModelPoint station = DroneNavigator.workStation(target, drone.cell(), drone.cls.grade());
        if (drone.pose.minus(station).length() > .001) {
            drone.lostWorkClearance = DroneNavigator.Clearance.BLOCKED;
            return Optional.of(RepairFaultCode.OUT_OF_RANGE);
        }
        DroneNavigator.Clearance clearance = workClearance(ship, drone, target, lastTick);
        if (clearance != DroneNavigator.Clearance.CLEAR) {
            drone.lostWorkClearance = clearance;
            return Optional.of(RepairFaultCode.OUT_OF_RANGE);
        }
        drone.lostWorkClearance = null;
        ModelPoint centre = cellOf(task.target()).centreInModel();
        double dx = centre.x() - drone.pose.x();
        double dy = centre.y() - drone.pose.y();
        double dz = centre.z() - drone.pose.z();
        if (dx * dx + dy * dy + dz * dz > tuning.workRange() * tuning.workRange()) {
            return Optional.of(RepairFaultCode.OUT_OF_RANGE);
        }
        return Optional.empty();
    }

    /** Moves a recipe from a drone's hold into escrow for one action, all or nothing. */
    boolean reserve(DroneId id, RepairActionKey action, List<RepairMaterial> materials) {
        Drone drone = drones.get(id);
        if (drone == null || drone.escrowAction != null || !drone.holds(materials)) {
            return false;
        }
        for (RepairMaterial material : materials) {
            take(drone.hold, material.type(), material.count());
        }
        drone.escrowAction = action;
        drone.escrow = List.copyOf(materials);
        return true;
    }

    /** Spends an action's escrow on a committed repair, once. */
    void consume(RepairActionKey action) {
        Drone drone = DroneId.ofActor(action.actor()).map(drones::get).orElse(null);
        if (drone != null && action.equals(drone.escrowAction)) {
            drone.escrowAction = null;
            drone.escrow = List.of();
        }
    }

    /** Returns an action's escrow to the hold, once. */
    void refundEscrow(RepairActionKey action) {
        Drone drone = DroneId.ofActor(action.actor()).map(drones::get).orElse(null);
        if (drone != null && action.equals(drone.escrowAction)) {
            for (RepairMaterial material : drone.escrow) {
                drone.hold.merge(material.type(), material.count(), Integer::sum);
            }
            drone.escrowAction = null;
            drone.escrow = List.of();
        }
    }

    // -----------------------------------------------------------------
    // views and counters
    // -----------------------------------------------------------------

    /** The installed cradle of a tracked drone, for transform and mechanism projection. */
    public Optional<DroneBaySite> homeBay(DroneId id) {
        Drone drone = drones.get(id);
        if (drone == null) {
            return Optional.empty();
        }
        return Optional.of(fleets.get(id.ship()).bays.get(drone.bay).site);
    }

    /** The target held by this drone's actual assignment in the ship frame, for its tools and work lights. */
    public Optional<RepairTarget> workTarget(DroneId id) {
        return presentationWork(id).map(Assignment::target);
    }

    /** A console, conduit or damaged component may also be a block target; the kind identifies the work. */
    public Optional<RepairKind> workKind(DroneId id) {
        return presentationWork(id).map(Assignment::kind);
    }

    /** Surface that actually exists for tool effects. An empty unsupported target has no weld contact. */
    public Optional<BlockCell> workSupport(DroneId id) {
        Drone drone = drones.get(id);
        if (drone == null || drone.state != DroneState.SCANNING && drone.state != DroneState.REPAIRING
                && drone.state != DroneState.VERIFYING) {
            return Optional.empty();
        }
        return presentationWork(id).flatMap(work -> navigator.support(id.ship(), work.cell, drone.cell(), lastTick));
    }

    /** The part or consumable currently held in the repair action's escrow. */
    public Optional<BlockTypeId> reservedPart(DroneId id) {
        Drone drone = drones.get(id);
        return drone == null || drone.escrow.isEmpty() ? Optional.empty() : Optional.of(drone.escrow.get(0).type());
    }

    private Optional<Assignment> presentationWork(DroneId id) {
        Drone drone = drones.get(id);
        return drone == null ? Optional.empty() : Optional.ofNullable(
                drone.assignment == null ? drone.inspected : drone.assignment);
    }

    /** @return one drone's telemetry */
    public Optional<DroneView> drone(DroneId id) {
        return Optional.ofNullable(drones.get(id)).map(RepairDroneSystem::view);
    }

    /** Builds a seat-only report while an authorized console is open. */
    public Optional<DroneConsoleReport> consoleReport(ShipKey ship) {
        Fleet fleet = fleets.get(ship);
        if (fleet == null || fleet.handle == null) {
            return Optional.empty();
        }
        List<DroneConsoleReport.Unit> units = new ArrayList<>();
        for (Drone drone : fleet.drones.values()) {
            Bay bay = fleet.bays.get(drone.bay);
            long ticks = drone.battery / drone.cls.flightDrainPerTick();
            int reserve = fleet.behavior.policy().reservePercent(fleet.behavior.reservePercent());
            ticks -= drone.cls.batteryTicks() * reserve / 100;
            if (!drone.state.docked()) {
                ticks -= estimatedReturnTicks(fleet, bay, drone);
            }
            int elapsed = 0;
            int total = 0;
            List<RepairMaterial> reserved = drone.escrow;
            if (bay.order != null) {
                DroneFabricationRecipe recipe = DroneFabricationRecipe.of(bay.order);
                elapsed = bay.orderTicks;
                total = recipe.ticks();
                reserved = recipe.materials();
            } else if (drone.serviceBill != null) {
                elapsed = drone.stateTicks;
                total = drone.serviceBill.ticks();
                reserved = drone.serviceBill.materials();
            }
            units.add(new DroneConsoleReport.Unit(view(drone), (int) Math.floorDiv(ticks, 20L), bay.powered,
                    materials(drone.hold), reserved, elapsed, total, Optional.ofNullable(bay.fault),
                    navigationView(fleet, bay, drone)));
        }
        List<RepairTask> tasks = board.tasks(fleet.handle);
        List<DroneConsoleReport.Task> rows = tasks.stream().limit(DroneConsoleReport.MAX_TASKS)
                .map(task -> new DroneConsoleReport.Task(task.id(), task.kind(), tiers.tierOf(task),
                        task.recipe().grade(), task.recipe().requiredTicks(), task.recipe().materials(),
                        fleet.assigned.contains(task.id()))).toList();
        List<DroneConsoleReport.Bay> bays = fleet.bays.values().stream().map(b -> new DroneConsoleReport.Bay(
                b.site.id(), b.site.largest(), Optional.ofNullable(b.order), b.orderTicks, b.powered,
                Optional.ofNullable(b.fault))).toList();
        return Optional.of(new DroneConsoleReport(ship, lock.locked(ship), fleet.behavior, fleet.bays.size(),
                fleet.lockerCapacity, materials(fleet.locker), bays, units, rows, tasks.size(), List.of()));
    }

    private DroneNavigationView navigationView(Fleet fleet, Bay bay, Drone drone) {
        List<ModelPoint> points = new ArrayList<>();
        points.add(drone.pose);
        if (drone.yieldGoal != null) {
            points.add(drone.yieldGoal);
        } else if (drone.route != null) {
            for (int i = drone.routeIndex; i < drone.route.size() && points.size() < DroneNavigationView.MAX_POINTS;
                    i++) {
                points.add(drone.state.homebound() && i + 1 == drone.route.size()
                        ? bay.site.mouthPosition() : drone.route.get(i).centreInModel());
            }
        }
        int waited = drone.waitStarted < 0 ? 0
                : (int) Math.min(Integer.MAX_VALUE, Math.max(0, lastTick.tick() - drone.waitStarted));
        return new DroneNavigationView(drone.navigation, waited, drone.replans,
                drone.state.docked() ? 0 : estimatedReturnTicks(fleet, bay, drone), drone.expandedNodes,
                Optional.ofNullable(drone.obstruction), points);
    }

    /** @return one ship's DRONES tab summary */
    public Optional<DroneFleetView> fleet(ShipKey ship) {
        Fleet fleet = fleets.get(ship);
        if (fleet == null) {
            return Optional.empty();
        }
        List<DroneView> views = fleet.drones.values().stream().map(RepairDroneSystem::view).toList();
        List<DroneFleetView.Fabrication> orders = new ArrayList<>();
        for (Bay bay : fleet.bays.values()) {
            if (bay.order != null) {
                orders.add(new DroneFleetView.Fabrication(bay.site.id(), bay.order, bay.orderTicks,
                        DroneClass.of(bay.order).fabricationTicks(), Optional.ofNullable(bay.fault)));
            }
        }
        return Optional.of(new DroneFleetView(ship, lock.locked(ship), fleet.behavior, views, fleet.lockerTotal(),
                fleet.lockerCapacity, orders));
    }

    private static DroneView view(Drone drone) {
        int percent = (int) (drone.battery * 100 / drone.cls.batteryCapacity());
        int held = drone.holdTotal() + drone.escrow.stream().mapToInt(RepairMaterial::count).sum();
        return new DroneView(drone.id, drone.bay, drone.designation, drone.cls.grade(), drone.state, drone.health,
                percent, held, drone.pose, Optional.ofNullable(drone.assignment).map(Assignment::task),
                drone.stateTicks, drone.paused, Optional.ofNullable(drone.fault));
    }

    /** @return drones launched since start */
    public long launches() {
        return launches;
    }

    /** @return repairs drones completed since start */
    public long repairsCompleted() {
        return repairsCompleted;
    }

    /** @return drones destroyed since start */
    public long destroyedCount() {
        return destroyedCount;
    }

    /** @return drones fabricated since start */
    public long fabricatedCount() {
        return fabricatedCount;
    }

    /** @return items moved from cargo into lockers since start */
    public long itemsResupplied() {
        return itemsResupplied;
    }

    /** @return items lost with drones destroyed in flight since start */
    public long itemsLost() {
        return itemsLost;
    }

    /** @return the navigator, for budget status */
    public DroneNavigator navigator() {
        return navigator;
    }

    // -----------------------------------------------------------------
    // persistence
    // -----------------------------------------------------------------

    /** @return every fleet changed since its last acknowledged save */
    public List<DroneFleetSnapshot> snapshotDirty() {
        List<DroneFleetSnapshot> dirty = new ArrayList<>();
        for (Fleet fleet : fleets.values()) {
            if (fleet.persistDirty) {
                dirty.add(snapshot(fleet));
            }
        }
        return dirty;
    }

    /** @return one fleet as it would be saved now */
    public Optional<DroneFleetSnapshot> snapshot(ShipKey ship) {
        return Optional.ofNullable(fleets.get(ship)).map(RepairDroneSystem::snapshot);
    }

    /** Marks saved fleets clean. */
    public void acknowledge(List<DroneFleetSnapshot> saved) {
        for (DroneFleetSnapshot snapshot : saved) {
            Fleet fleet = fleets.get(snapshot.ship());
            if (fleet != null) {
                fleet.persistDirty = false;
            }
        }
    }

    /** @return ships whose saved fleet should be deleted */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    /** Forgets acknowledged retirements. */
    public void acknowledgeRetired(Set<ShipKey> done) {
        retired.removeAll(done);
    }

    private static DroneFleetSnapshot snapshot(Fleet fleet) {
        List<DroneBaySnapshot> bays = new ArrayList<>();
        for (Bay bay : fleet.bays.values()) {
            bays.add(new DroneBaySnapshot(bay.site, Optional.ofNullable(bay.order), bay.orderTicks));
        }
        List<DroneSnapshot> saved = new ArrayList<>();
        for (Drone drone : fleet.drones.values()) {
            List<RepairMaterial> escrow = drone.escrow;
            if (drone.serviceBill != null) {
                escrow = merge(escrow, drone.serviceBill.materials());
            }
            saved.add(new DroneSnapshot(drone.id, drone.bay, drone.cls.grade(), drone.designation,
                    drone.tethered ? DroneState.DISABLED_ADRIFT : resumableState(drone, fleet.bays.get(drone.bay)),
                    drone.health, drone.battery, drone.pose, materials(drone.hold),
                    merge(List.of(), escrow), drone.paused));
        }
        return new DroneFleetSnapshot(fleet.ship, fleet.behavior, materials(fleet.locker),
                Math.max(fleet.lockerCapacity, fleet.lockerTotal()), bays, saved, fleet.nextSequence);
    }

    /** Live actions and timed transitions never survive a save: each saved state is one a load can resume. */
    private static DroneState resumableState(Drone drone, Bay bay) {
        if (bay.site.design() != dev.voidcraft.model.drone.DroneBayDesign.LEGACY
                && (drone.state == DroneState.DOCKING
                || drone.state == DroneState.PREFLIGHT && !drone.pose.equals(bay.site.dockPosition()))) {
            return DroneState.DOCKING;
        }
        DroneState state = drone.state;
        return switch (state) {
            case SERVICING, POWERING_UP, PREFLIGHT, CLAMPED -> DroneState.DOCKED_CHARGING;
            case TRANSIT, SCANNING, REPAIRING, VERIFYING, RETRACT_TOOLS -> DroneState.HOLDING;
            case DOCKING -> DroneState.RETURN_APPROACH;
            default -> state;
        };
    }

    /**
     * Installs a saved fleet, replacing any held for the ship. A docked drone's hold and escrow (a servicing bill
     * included) go back to the locker; an away drone's escrow goes back to its hold. Either way each item lands in
     * exactly one place, because no repair action survives a restart.
     */
    public void install(DroneFleetSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Fleet fleet = new Fleet(snapshot.ship(), snapshot.lockerCapacity());
        fleet.behavior = snapshot.behavior();
        fleet.nextSequence = snapshot.nextActionSequence();
        for (RepairMaterial material : snapshot.locker()) {
            fleet.locker.merge(material.type(), material.count(), Integer::sum);
        }
        for (DroneBaySnapshot saved : snapshot.bays()) {
            Bay bay = new Bay(saved.site(), fleet.bays.size() + 1);
            bay.order = saved.order().orElse(null);
            bay.orderTicks = saved.orderProgressTicks();
            if (fleet.bays.put(saved.site().id(), bay) != null) {
                throw new IllegalArgumentException("duplicate bay " + saved.site().id());
            }
        }
        for (DroneSnapshot saved : snapshot.drones()) {
            Bay home = fleet.bays.get(saved.bay());
            if (home == null || !saved.id().equals(DroneId.of(snapshot.ship(), home.slot))) {
                throw new IllegalArgumentException(saved.id() + " does not belong to this fit-out");
            }
            Drone drone = new Drone(saved.id(), saved.bay(), DroneClass.of(saved.grade()), saved.designation(),
                    saved.pose());
            drone.state = saved.state();
            drone.health = saved.health();
            drone.battery = saved.battery();
            drone.paused = saved.paused();
            drone.wantsService = saved.health() > 0 && saved.health() * 2 < drone.cls.maxHealth();
            for (RepairMaterial material : saved.hold()) {
                drone.hold.merge(material.type(), material.count(), Integer::sum);
            }
            for (RepairMaterial material : saved.escrow()) {
                drone.hold.merge(material.type(), material.count(), Integer::sum);
            }
            if (drone.state.docked() || drone.state == DroneState.DESTROYED) {
                unloadToLocker(fleet, drone);
                drone.pose = home.site.dockPosition();
            }
            if (fleet.drones.put(drone.id, drone) != null) {
                throw new IllegalArgumentException("duplicate saved drone " + drone.id);
            }
        }
        fleet.handle = handles.get(snapshot.ship());
        fleet.persistDirty = false;
        // Publish both indices only after every saved slot and occupant has been validated.
        // A restored fleet has new actor lifetimes; discard pending requests and geometry from the replaced fit.
        navigator.forget(snapshot.ship());
        Fleet old = fleets.put(snapshot.ship(), fleet);
        if (old != null) {
            old.drones.keySet().forEach(drones::remove);
        }
        drones.putAll(fleet.drones);
        retired.remove(snapshot.ship());
    }

    private static List<RepairMaterial> materials(Map<BlockTypeId, Integer> stock) {
        TreeMap<BlockTypeId, Integer> sorted = new TreeMap<>(TYPE_ORDER);
        sorted.putAll(stock);
        List<RepairMaterial> list = new ArrayList<>(sorted.size());
        sorted.forEach((type, count) -> list.add(new RepairMaterial(type, count)));
        return list;
    }

    private static List<RepairMaterial> merge(List<RepairMaterial> a, List<RepairMaterial> b) {
        Map<BlockTypeId, Integer> stock = new HashMap<>();
        for (RepairMaterial material : a) {
            stock.merge(material.type(), material.count(), Integer::sum);
        }
        for (RepairMaterial material : b) {
            stock.merge(material.type(), material.count(), Integer::sum);
        }
        return materials(stock);
    }

    // -----------------------------------------------------------------
    // internals
    // -----------------------------------------------------------------

    private Fleet fleetOrThrow(ShipKey ship) {
        Fleet fleet = fleets.get(Objects.requireNonNull(ship, "ship"));
        if (fleet == null) {
            throw new IllegalArgumentException(ship + " is not fitted with drone bays");
        }
        return fleet;
    }

    private static DroneFaultCode faultOf(RepairFaultCode fault) {
        return switch (fault) {
            case DRONE_FLEET_BATTLE_DISABLED -> DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED;
            case GRADE_TOO_LOW -> DroneFaultCode.GRADE_TOO_LOW;
            case MATERIAL_MISSING, TOOL_MISSING -> DroneFaultCode.MATERIAL_MISSING;
            case OUT_OF_RANGE -> DroneFaultCode.UNREACHABLE;
            default -> DroneFaultCode.TASK_UNAVAILABLE;
        };
    }

    static BlockCell cellOf(RepairTarget target) {
        return target instanceof RepairTarget.Component component ? component.cell()
                : ((RepairTarget.Block) target).cell();
    }

    private enum Outcome {
        DISPATCHED,
        PENDING,
        FAILED
    }

    private record Ranked(RepairTask task, RepairPriorityTier tier) {
    }

    private record Assignment(RepairTaskId task, RepairTarget target, BlockCell cell, RepairKind kind) {
    }

    private record Attempt(DroneId drone, RepairTaskId task) {}

    private record Motion(ModelPoint from, ModelPoint to) {}

    private record Standing(DroneId drone, ModelPoint pose) {
        boolean stillPresent(Fleet fleet) {
            Drone other = fleet.drones.get(drone);
            return other != null && other.state != DroneState.DESTROYED && pose.equals(other.pose);
        }
    }

    private record Surroundings(List<BlockRegion> bays, List<Standing> standing, List<ReservedSpace> spaces) {}

    private static final class Fleet {
        final ShipKey ship;
        final int lockerCapacity;
        final Map<BlockTypeId, Integer> locker = new HashMap<>();
        final LinkedHashMap<DroneBayId, Bay> bays = new LinkedHashMap<>();
        final LinkedHashMap<DroneId, Drone> drones = new LinkedHashMap<>();
        final Set<RepairTaskId> assigned = new HashSet<>();
        final Map<RepairTaskId, Long> cooldown = new HashMap<>();
        final Map<Attempt, Long> routeCooldown = new HashMap<>();
        final Map<DroneId, Motion> movements = new HashMap<>();
        final Map<BlockTypeId, Integer> demand = new LinkedHashMap<>();
        ShipHandle handle;
        DroneBehavior behavior = DroneBehavior.DEFAULT;
        long nextSequence = 1;
        long seenVersion = -1;
        long lastEvaluated = Long.MIN_VALUE / 2;
        long stabilizedTick = Long.MIN_VALUE;
        boolean dirty = true;
        boolean persistDirty = true;
        boolean locked;
        int cursor;

        Fleet(ShipKey ship, int lockerCapacity) {
            this.ship = ship;
            this.lockerCapacity = lockerCapacity;
        }

        int lockerTotal() {
            int total = 0;
            for (int count : locker.values()) {
                total += count;
            }
            return total;
        }
    }

    private static final class Bay {
        DroneBaySite site;
        final int slot;
        ComponentGrade order;
        int orderTicks;
        boolean powered;
        DroneFaultCode fault;

        Bay(DroneBaySite site, int slot) {
            this.site = site;
            this.slot = slot;
        }
    }

    private static final class Drone {
        final DroneId id;
        final DroneBayId bay;
        final DroneClass cls;
        final String designation;
        final Map<BlockTypeId, Integer> hold = new HashMap<>();
        DroneState state = DroneState.DOCKED_IDLE;
        int health;
        long battery;
        ModelPoint pose;
        int stateTicks;
        boolean paused;
        boolean wantsService;
        boolean tethered;
        DroneFaultCode fault;
        Assignment assignment;
        Assignment inspected;
        RepairTaskId manualTask;
        RepairActionKey action;
        RepairActionKey escrowAction;
        List<RepairMaterial> escrow = List.of();
        DroneServicingCost serviceBill;
        List<BlockCell> route;
        int routeIndex;
        double speed;
        int returnAttempts;
        DroneNavigationStatus navigation = DroneNavigationStatus.IDLE;
        DroneNavigator.Request search;
        DroneNavigator.Clearance lostWorkClearance;
        RepairTaskId plannedTask;
        BlockCell plannedFrom;
        List<BlockCell> plannedPath;
        long verifiedReturnTicks;
        int recoveryDelayTicks;
        long recoveryEstimateTick = -1;
        long waitStarted = -1;
        long bayWaitStarted = -1;
        long lastBayProgressTick = -1;
        long bayRetryAt;
        long cargoWaitStarted = -1;
        int cargoReadyItems;
        long trafficWaitStarted = -1;
        long retryAt;
        int limitRetries;
        int replans;
        int expandedNodes;
        ModelPoint obstruction;
        ModelPoint yieldGoal;
        DroneId bayYieldOwner;
        DroneId yieldTo;
        DroneId heldUpBy;
        long heldUpTick = -1;
        ModelPoint stoodAt;
        long stoodSince;
        Surroundings round;
        long holdUntil;
        boolean cornered;
        boolean carrierBlocked;
        boolean carrierUnknown;

        Drone(DroneId id, DroneBayId bay, DroneClass cls, String designation, ModelPoint pose) {
            this.id = id;
            this.bay = bay;
            this.cls = cls;
            this.designation = designation;
            this.pose = pose;
            this.health = cls.maxHealth();
        }

        BlockCell cell() {
            return new BlockCell((int) Math.floor(pose.x()), (int) Math.floor(pose.y()), (int) Math.floor(pose.z()));
        }

        void setRoute(List<BlockCell> cells) {
            route = List.copyOf(cells);
            routeIndex = 0;
            speed = 0;
        }

        int holdTotal() {
            int total = 0;
            for (int count : hold.values()) {
                total += count;
            }
            return total;
        }

        boolean holds(List<RepairMaterial> materials) {
            for (RepairMaterial material : materials) {
                if (hold.getOrDefault(material.type(), 0) < material.count()) {
                    return false;
                }
            }
            return true;
        }
    }
}
