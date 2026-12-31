package dev.voidcraft.domain.repair;

import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterialCatalog;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTaskPersistEntry;
import dev.voidcraft.model.repair.RepairShipSnapshot;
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
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Bounded server-authoritative physical repair work loop.
 *
 * <p>Damage creates tasks only after commit, an actor reserves material before work starts, and
 * every completion rechecks access plus target state before committing in P8. The inventory port
 * holds material in escrow, so a failed or interrupted action refunds exactly once and a committed
 * block or component outcome never depends on an after-the-fact inventory mutation.
 *
 * <p><b>Every kind of physical damage, not only the damage engine's (ADR-0068).</b> A committed
 * {@code DamageEngine} plan still reports its own work orders. Reactor heat, emitter overload, weapon
 * overheat and fire damage a component through the registry directly, so this system is also a
 * registry commit listener: a component a {@link ComponentCause#DAMAGE} mutation left below full
 * health is owed a {@link RepairKind#COMPONENT} task, and a fire that burns a block through is
 * reported by {@link #reportDestroyedBlocks}. Events are only noted when they arrive and settled at
 * the next {@link #advance}, so a plan the engine rolls back leaves nothing behind, and the cost is
 * one map lookup per event plus one bounded pass over the components that actually changed.
 *
 * <p><b>Tasks end when their damage does.</b> The same settling pass drops a component task whose
 * component was repaired by any path, removed, or moved to another ship, and a block task whose cell
 * was rebuilt by hand; the Damage Control list and the ship condition therefore never keep reporting
 * damage that is no longer there.
 */
@CalledOn(ThreadRole.GAME)
public final class RepairSystem implements
        DamageCommitObserver, RepairTaskSource, ShipLifecycleListener, ComponentListener, ShipStructureListener {

    /** The most changed components or rebuilt cells waiting to be settled; the rest wait for the next event. */
    public static final int MAX_PENDING = 4_096;

    private final List<RepairCommitObserver> commitObservers = new ArrayList<>();
    private long commitObserverFailures;

    /** Registers a read-only observer of successfully completed repairs. */
    public void addCommitObserver(RepairCommitObserver observer) {
        commitObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** @return failures contained after repair committed; they cannot undo it */
    public long commitObserverFailures() {
        return commitObserverFailures;
    }

    private static final String COMPONENT_DAMAGE_CAUSE = "component-damage";

    private static final Comparator<RepairTask> TASK_ORDER = Comparator.comparingLong(task -> task.id().value());

    private final RepairTuning tuning;
    private final ShipBlockPort blocks;
    private final ComponentRegistry components;
    private final RepairAccessPort access;
    private final RepairInventoryPort inventory;
    private final Optional<RepairHazardPort> hazards;
    private final Optional<EmergencyCableSystem> emergencyCables;
    private final Optional<RepairCoolantPort> coolant;
    private final LongSupplier planIds;
    private final Map<RepairTaskId, RepairTask> tasks = new LinkedHashMap<>();
    private final Map<ShipKey, LinkedHashSet<RepairTaskId>> taskIdsByShip = new LinkedHashMap<>();
    private final Map<TaskFingerprint, RepairTaskId> taskByTarget = new LinkedHashMap<>();
    private final Map<RepairActionKey, ActiveRepair> active = new LinkedHashMap<>();
    private final Map<RepairTaskId, RepairActionKey> activeByTask = new LinkedHashMap<>();
    private final LinkedHashMap<RepairActionKey, RepairResult> results = new LinkedHashMap<>();
    private final Map<ShipKey, Long> taskVersions = new LinkedHashMap<>();
    /** Per ship, the least region holding every cell her block work is at, as of a task version. */
    private final Map<ShipKey, HeldCells> heldCells = new HashMap<>();
    private final Set<ShipKey> dirtyShips = new LinkedHashSet<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    private final Set<ShipKey> installedShips = new LinkedHashSet<>();
    private final Map<Long, LinkedHashSet<RepairTaskId>> tasksByComponent = new LinkedHashMap<>();
    private final Map<ShipKey, ShipHandle> handles = new LinkedHashMap<>();
    private final LinkedHashMap<ComponentKey, ShipKey> pendingComponents = new LinkedHashMap<>();
    private final LinkedHashSet<RepairTaskId> pendingRefills = new LinkedHashSet<>();
    private long nextTaskId = 1L;
    public RepairSystem(
            RepairTuning tuning,
            ShipBlockPort blocks,
            ComponentRegistry components,
            RepairAccessPort access,
            RepairInventoryPort inventory,
            Optional<RepairHazardPort> hazards,
            Optional<EmergencyCableSystem> emergencyCables,
            Optional<RepairCoolantPort> coolant,
            LongSupplier planIds) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.components = Objects.requireNonNull(components, "components");
        this.access = Objects.requireNonNull(access, "access");
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.hazards = Objects.requireNonNull(hazards, "hazards");
        this.emergencyCables = Objects.requireNonNull(emergencyCables, "emergencyCables");
        this.coolant = Objects.requireNonNull(coolant, "coolant");
        this.planIds = Objects.requireNonNull(planIds, "planIds");
    }

    /**
     * Records a bounded server-issued work order. Repeated reports for the same physical target
     * return its existing task instead of growing a queue or duplicating a repair outcome.
     */
    public Optional<RepairTaskId> report(
            ShipHandle ship, RepairKind kind, RepairTarget target, String causeRef, TickStamp tick) {
        return report(ship, kind, target, defaultReplacement(kind), causeRef, tick);
    }

    /**
     * Records a bounded work order with the exact damaged block type the server observed.
     *
     * <p>Only damage and server-side placement code call this overload. A player request still
     * names only a task, so it cannot turn a hull breach into a different block or a console into
     * another role.
     */
    public Optional<RepairTaskId> report(
            ShipHandle ship,
            RepairKind kind,
            RepairTarget target,
            BlockTypeId replacement,
            String causeRef,
            TickStamp tick) {
        return report(ship, kind, target, replacement, Optional.empty(), causeRef, tick);
    }

    private Optional<RepairTaskId> report(
            ShipHandle ship,
            RepairKind kind,
            RepairTarget target,
            BlockTypeId replacement,
            Optional<ComponentGrade> destroyedComponent,
            String causeRef,
            TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(tick, "tick");
        if (!compatible(kind, target)) {
            throw new IllegalArgumentException(kind + " cannot repair " + target.getClass().getSimpleName());
        }
        TaskFingerprint fingerprint = TaskFingerprint.of(ship.ship(), kind, target);
        RepairTaskId existing = taskByTarget.get(fingerprint);
        if (existing == null && rebuild(kind) && target instanceof RepairTarget.Block block) {
            // What was lost here first is what is owed, not what stood in its hole since.
            existing = rebuildAt(ship.ship(), block.cell()).map(RepairTask::id).orElse(null);
        }
        if (existing != null) {
            return Optional.of(existing);
        }
        LinkedHashSet<RepairTaskId> ids = taskIdsByShip.computeIfAbsent(ship.ship(), ignored -> new LinkedHashSet<>());
        if (ids.size() >= tuning.maxTasksPerShip()) {
            return Optional.empty();
        }
        RepairTaskId id = new RepairTaskId(nextTaskId);
        nextTaskId = Math.addExact(nextTaskId, 1L);
        RepairTask task = new RepairTask(id, ship, kind, target,
                tuning.catalog().recipeFor(tuning.recipes().get(kind), replacement,
                        componentGrade(ship.ship(), target, destroyedComponent)),
                replacement, causeRef);
        tasks.put(id, task);
        ids.add(id);
        taskByTarget.put(fingerprint, id);
        index(task);
        bumpTaskVersion(ship.ship());
        return Optional.of(id);
    }

    /**
     * Reports blocks a server-side hazard — a fire burning through its fuel — removed outright, which
     * no damage plan describes. Each is owed the same rebuild a destroyed block from a hit is.
     *
     * @param ship the ship
     * @param destroyed each removed cell and the block type that stood there
     * @param causeRef what removed them
     * @param tick the committing tick
     * @return how many work orders exist for them afterwards
     */
    public int reportDestroyedBlocks(
            ShipHandle ship, Map<BlockCell, BlockTypeId> destroyed, String causeRef, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(destroyed, "destroyed");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(tick, "tick");
        int reported = 0;
        for (Map.Entry<BlockCell, BlockTypeId> each : destroyed.entrySet()) {
            if (report(ship, kindFor(each.getValue()), new RepairTarget.Block(each.getKey()), each.getValue(),
                    componentAt(ship.ship(), each.getKey(), null), causeRef, tick).isPresent()) {
                reported++;
            }
        }
        return reported;
    }

    /**
     * The cells of one ship's destroyed blocks still owed a rebuild: every open hull, conduit,
     * console and coolant-line block task, in task order. Bounded by the tuning's task cap.
     *
     * @param ship the ship
     * @return the cells
     */
    public List<BlockCell> destroyedBlockCells(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<BlockCell> cells = new ArrayList<>();
        for (RepairTaskId id : taskIdsByShip.getOrDefault(ship, new LinkedHashSet<>())) {
            RepairTask task = tasks.get(id);
            if (task != null && task.target() instanceof RepairTarget.Block block && rebuild(task.kind())) {
                cells.add(block.cell());
            }
        }
        return List.copyOf(cells);
    }

    /**
     * Whether damage took the block from a cell and its rebuild is not settled yet: asked by component discovery, which
     * must not take a block that was put back by hand for the wreck of the one that was lost.
     *
     * @param ship the ship
     * @param cell the cell
     * @return true from the loss until the rebuild is settled
     */
    public boolean lostBlockAt(ShipKey ship, BlockCell cell) {
        return rebuildAt(ship, cell).isPresent();
    }

    /**
     * Whether the block damage took from a cell is still owed there, whatever the cell holds now: asked by component
     * discovery, so a destroyed component keeps its destroyed record while water runs into its hole and out again.
     *
     * @param ship the ship
     * @param cell the cell
     * @return true from the loss until the cell is rebuilt; a cell that cannot be read is taken to be owed still
     */
    public boolean owesRebuild(ShipKey ship, BlockCell cell) {
        Optional<RepairTask> owed = rebuildAt(ship, cell);
        if (owed.isEmpty()) {
            return false;
        }
        var sampled = blocks.sample(owed.orElseThrow().ship(), cell);
        return !sampled.isAvailable() || stillOwed(owed.orElseThrow(), sampled.orElseThrow());
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        boolean damage = event.cause() == ComponentCause.DAMAGE;
        if (damage || tasksByComponent.containsKey(event.component().value())) {
            notePending(event.component(), event.ship());
        }
        if (event instanceof ComponentEvent.OwnershipTransferred moved
                && tasksByComponent.containsKey(moved.component().value())) {
            notePending(moved.component(), moved.before().ship());
        }
    }

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Objects.requireNonNull(change, "change");
        for (RepairTaskId id : taskIdsByShip.getOrDefault(change.ship().ship(), new LinkedHashSet<>())) {
            RepairTask task = tasks.get(id);
            if (task != null && task.target() instanceof RepairTarget.Block block && rebuild(task.kind())
                    && change.region().contains(block.cell()) && pendingRefills.size() < MAX_PENDING) {
                pendingRefills.add(id);
            }
        }
    }

    /**
     * Settles every component change and rebuilt cell noted since the last call: work owed for new
     * damage, and work no longer owed because the damage is gone. {@link #advance} calls it first.
     *
     * @param tick the settling tick
     * @return how many tasks were created or dropped
     */
    public int settle(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int changed = 0;
        List<Map.Entry<ComponentKey, ShipKey>> changedComponents = List.copyOf(pendingComponents.entrySet());
        pendingComponents.clear();
        for (Map.Entry<ComponentKey, ShipKey> each : changedComponents) {
            changed += settleComponent(each.getKey(), each.getValue(), tick);
        }
        List<RepairTaskId> refills = List.copyOf(pendingRefills);
        pendingRefills.clear();
        for (RepairTaskId id : refills) {
            changed += settleRefill(id, tick);
        }
        return changed;
    }

    private void notePending(ComponentKey component, ShipKey ship) {
        if (pendingComponents.containsKey(component) || pendingComponents.size() < MAX_PENDING) {
            pendingComponents.put(component, ship);
        }
    }

    private int settleComponent(ComponentKey key, ShipKey ship, TickStamp tick) {
        Optional<ComponentRecord> found = components.get(key, ship).value();
        if (found.isEmpty()) {
            // Removed, or now another ship's: nothing here is owed work on it any more.
            return dropComponentTasks(key, ship, null);
        }
        ComponentRecord record = found.get();
        ShipHandle handle = handles.get(ship);
        boolean damaged = record.health().current() < record.health().maximum()
                || record.operatingState() != ComponentOperatingState.OPERATIONAL;
        RepairTarget target = new RepairTarget.Component(record.key(), record.revision(), record.placement().cell());
        int changed = 0;
        Optional<RepairFaultCode> fault = damaged && handle != null
                ? componentFault(handle, record) : Optional.empty();
        if (!damaged || fault.orElse(null) == RepairFaultCode.STALE_TARGET) {
            changed += dropComponentTasks(key, ship, RepairKind.COMPONENT);
        } else if (handle != null && fault.isEmpty()
                && !taskByTarget.containsKey(TaskFingerprint.of(ship, RepairKind.COMPONENT, target))
                && report(handle, RepairKind.COMPONENT, target, COMPONENT_DAMAGE_CAUSE, tick).isPresent()) {
            changed++;
        }
        if (handle != null && coolant.isPresent()) {
            if (coolant.get().needsRepair(handle, key)) {
                if (!taskByTarget.containsKey(TaskFingerprint.of(ship, RepairKind.COOLANT_PATH, target))
                        && report(handle, RepairKind.COOLANT_PATH, target, COMPONENT_DAMAGE_CAUSE, tick).isPresent()) {
                    changed++;
                }
            } else {
                changed += dropComponentTasks(key, ship, RepairKind.COOLANT_PATH);
            }
        }
        return changed;
    }

    /**
     * Whether a damaged component is already covered by a block task at its own cell: a hit that
     * took its block with it is rebuilt as a block, and the rebuild removes the destroyed record.
     */
    private boolean covered(ShipKey ship, ComponentRecord record) {
        return rebuildAt(ship, record.placement().cell()).isPresent();
    }

    /** The rebuild owed at one cell, whichever kind of block was lost there. */
    private Optional<RepairTask> rebuildAt(ShipKey ship, BlockCell cell) {
        RepairTarget target = new RepairTarget.Block(cell);
        for (RepairKind kind : RepairKind.values()) {
            RepairTaskId id = rebuild(kind) ? taskByTarget.get(TaskFingerprint.of(ship, kind, target)) : null;
            if (id != null) {
                return Optional.ofNullable(tasks.get(id));
            }
        }
        return Optional.empty();
    }

    /** A later hit can take the block between reporting component damage and committing the repair. */
    private Optional<RepairFaultCode> componentFault(ShipHandle ship, ComponentRecord record) {
        if (covered(ship.ship(), record)) {
            return Optional.of(RepairFaultCode.STALE_TARGET);
        }
        var sampled = blocks.sample(ship, record.placement().cell());
        if (!sampled.isAvailable()) {
            return Optional.of(RepairFaultCode.SHIP_UNAVAILABLE);
        }
        return vacant(sampled.orElseThrow().type()) ? Optional.of(RepairFaultCode.STALE_TARGET) : Optional.empty();
    }

    /**
     * Whether a cell still owes its hull: empty, flooded or burning ({@link OpenCells}), or held only by an emergency
     * breach field (ADR-0148), which is energy over a hole and repairs nothing. Placing plating into it is the repair.
     */
    private static boolean vacant(BlockTypeId standing) {
        return OpenCells.isOpen(standing) || standing.equals(BREACH_FIELD);
    }

    private static final MaterialCatalog DAMAGE_MATERIALS = ProductionMaterialCatalog.create();

    /** The spent plate can remain as its damage material's slag until the original armour is rebuilt. */
    private static boolean canReplaceDamage(RepairTask task, BlockTypeId standing) {
        return vacant(standing) || (!standing.equals(task.replacement())
                && DAMAGE_MATERIALS.profileOf(task.replacement()).remnant().equals(standing));
    }

    /**
     * Whether a rebuild is still owed with this in its cell. The lost block closed the cell, and a chest, a fence or a
     * torch put there does not, so none of them is the rebuild; nor is a temporary emergency cable, which expires.
     * Whatever is put in the place of a block that let air past itself is.
     */
    private static boolean stillOwed(RepairTask task, BlockSample standing) {
        if (canReplaceDamage(task, standing.type()) || standing.type().equals(PowerTypes.EMERGENCY_CABLE_BLOCK)) {
            return true;
        }
        return !ProductionSealCatalog.closes(standing) && !standing.type().equals(task.replacement())
                && ProductionSealCatalog.closes(new BlockSample(standing.cell(), task.replacement(), true));
    }

    private static final BlockTypeId BREACH_FIELD = new BlockTypeId("voidcraft", "breach_field");

    private int dropComponentTasks(ComponentKey key, ShipKey ship, RepairKind only) {
        LinkedHashSet<RepairTaskId> ids = tasksByComponent.get(key.value());
        if (ids == null) {
            return 0;
        }
        int dropped = 0;
        for (RepairTaskId id : List.copyOf(ids)) {
            RepairTask task = tasks.get(id);
            if (task == null || !task.ship().ship().equals(ship) || only != null && task.kind() != only) {
                continue;
            }
            interruptTask(id, RepairFaultCode.STALE_TARGET);
            discard(id);
            dropped++;
        }
        return dropped;
    }

    private int settleRefill(RepairTaskId id, TickStamp tick) {
        RepairTask task = tasks.get(id);
        if (task == null || !(task.target() instanceof RepairTarget.Block block)) {
            return 0;
        }
        var sampled = blocks.sample(task.ship(), block.cell());
        if (!sampled.isAvailable()) {
            return 0;
        }
        if (stillOwed(task, sampled.orElseThrow())) {
            return 0;
        }
        // Rebuilt by hand. Discovery may not have reached the cell yet, and must find no wreck there when it does.
        interruptTask(id, RepairFaultCode.STALE_TARGET);
        clearDestroyedComponentAt(task, block.cell(), tick);
        discard(id);
        return 1;
    }

    private void interruptTask(RepairTaskId id, RepairFaultCode fault) {
        RepairActionKey action = activeByTask.get(id);
        if (action != null) {
            ActiveRepair work = active.get(action);
            if (work != null) {
                interrupt(action, work, fault);
            }
        }
    }

    private static boolean rebuild(RepairKind kind) {
        return switch (kind) {
            case HULL_SEAL, CONDUIT, CONSOLE, COOLANT_PATH -> true;
            case COMPONENT, SUPPRESS_HAZARD, EMERGENCY_CABLE, MAINTAIN_EMERGENCY_CABLE -> false;
        };
    }

    private void index(RepairTask task) {
        if (task.target() instanceof RepairTarget.Component component) {
            tasksByComponent.computeIfAbsent(component.key().value(), ignored -> new LinkedHashSet<>()).add(task.id());
        }
    }

    private void unindex(RepairTask task) {
        if (task.target() instanceof RepairTarget.Component component) {
            tasksByComponent.computeIfPresent(component.key().value(), (key, ids) -> {
                ids.remove(task.id());
                return ids.isEmpty() ? null : ids;
            });
        }
    }


    /** Starts one idempotent repair action after access and resource escrow validation. */
    public RepairResult start(RepairRequest request, TickStamp tick) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(tick, "tick");
        RepairResult prior = results.get(request.key());
        if (prior != null) {
            return prior;
        }
        ActiveRepair inFlight = active.get(request.key());
        if (inFlight != null) {
            return inFlight.status();
        }
        RepairTask task = tasks.get(request.task());
        if (task == null) {
            return remember(RepairResult.refused(request.key(), request.task(), RepairFaultCode.UNKNOWN_TASK));
        }
        if (!task.target().equals(request.target())) {
            return remember(RepairResult.refused(request.key(), task.id(), RepairFaultCode.TASK_TARGET_MISMATCH));
        }
        if (active.size() >= tuning.maxActiveActions() || activeByTask.containsKey(task.id())) {
            return remember(RepairResult.refused(request.key(), task.id(), RepairFaultCode.TASK_BUSY));
        }
        Optional<RepairFaultCode> accessFault = access.validate(request.key(), task);
        if (accessFault.isPresent()) {
            return remember(RepairResult.refused(request.key(), task.id(), accessFault.get()));
        }
        Optional<RepairFaultCode> targetFault = targetFault(task);
        if (targetFault.isPresent()) {
            return remember(RepairResult.refused(request.key(), task.id(), targetFault.get()));
        }
        Optional<RepairReservation> reservation =
                inventory.reserve(request.key(), task.recipe().tool(), task.recipe().materials());
        if (reservation.isEmpty()) {
            return remember(RepairResult.refused(request.key(), task.id(), RepairFaultCode.MATERIAL_MISSING));
        }
        RepairResult status = RepairResult.started(request.key(), task.id());
        active.put(request.key(), new ActiveRepair(task, reservation.get(), 0, tick.tick(), status, healthOf(task)));
        activeByTask.put(task.id(), request.key());
        return status;
    }

    /**
     * Starts a crew-requested temporary cable placement or maintenance action.
     *
     * <p>Unlike damage-derived work, an emergency connection has no preceding damage plan to mint
     * its task. This method derives the task from the authoritative cell sample, immediately runs
     * the ordinary access and escrow gate, and drops a newly created task again when admission
     * refuses it. A failed cable click therefore cannot fill a ship's durable damage-control queue.
     */
    public Optional<RepairResult> startEmergencyCable(
            RepairActionKey action, ShipHandle ship, BlockCell cell, String causeRef, TickStamp tick) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(tick, "tick");
        if (emergencyCables.isEmpty()) {
            return Optional.empty();
        }
        var sampled = blocks.sample(ship, cell);
        if (!sampled.isAvailable()) {
            return Optional.empty();
        }
        RepairKind kind;
        if (sampled.orElseThrow().type().equals(PowerTypes.EMERGENCY_CABLE_BLOCK)
                && emergencyCables.orElseThrow().contains(ship, cell)) {
            kind = RepairKind.MAINTAIN_EMERGENCY_CABLE;
        } else if (OpenCells.isOpen(sampled.orElseThrow().type())) {
            kind = RepairKind.EMERGENCY_CABLE;
        } else {
            return Optional.empty();
        }
        RepairTarget target = new RepairTarget.Block(cell);
        TaskFingerprint fingerprint = TaskFingerprint.of(ship.ship(), kind, target);
        boolean created = !taskByTarget.containsKey(fingerprint);
        Optional<RepairTaskId> task = report(ship, kind, target, causeRef, tick);
        if (task.isEmpty()) {
            return Optional.empty();
        }
        RepairResult result = start(new RepairRequest(action, task.orElseThrow(), target), tick);
        if (created && result.status() == RepairStatus.REFUSED) {
            discard(task.orElseThrow());
        }
        return Optional.of(result);
    }

    /** Advances bounded active work and refunds any action whose server-side access is interrupted. */
    public void advance(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        settle(tick);
        holdTaskCellsResident();
        for (RepairActionKey key : List.copyOf(active.keySet())) {
            ActiveRepair work = active.get(key);
            if (work == null) {
                continue;
            }
            Optional<RepairFaultCode> accessFault = access.validate(key, work.task());
            if (accessFault.isPresent()) {
                interrupt(key, work, accessFault.get());
                continue;
            }
            if (work.status().status() == RepairStatus.READY_TO_COMMIT) {
                active.put(key, new ActiveRepair(work.task(), work.reservation(), work.progressTicks(), tick.tick(),
                        work.status(), work.startHealth()));
                continue;
            }
            int progress = work.progressTicks() + 1;
            RepairResult status = progress >= work.task().recipe().requiredTicks()
                    ? RepairResult.ready(key, work.task().id())
                    : RepairResult.started(key, work.task().id());
            active.put(key, new ActiveRepair(work.task(), work.reservation(), progress, tick.tick(), status,
                    work.startHealth()));
        }
    }

    /** Commits ready repairs through normal block, component, and hazard paths in P8. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commit(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int committed = 0;
        for (RepairActionKey key : List.copyOf(active.keySet())) {
            if (committed >= tuning.maxCommitsPerTick()) {
                break;
            }
            ActiveRepair work = active.get(key);
            if (work == null || work.status().status() != RepairStatus.READY_TO_COMMIT) {
                continue;
            }
            Optional<RepairFaultCode> targetFault = work.lastValidatedTick() == tick.tick()
                    ? targetFault(work.task())
                    : Optional.of(RepairFaultCode.INTERRUPTED);
            if (targetFault.isEmpty() && work.startHealth() >= 0 && healthOf(work.task()) != work.startHealth()) {
                targetFault = Optional.of(RepairFaultCode.STALE_TARGET);
            }
            if (targetFault.isPresent()) {
                interrupt(key, work, targetFault.get());
                continue;
            }
            if (!commitPhysical(work.task(), tick)) {
                interrupt(key, work, RepairFaultCode.COMMIT_REFUSED);
                continue;
            }
            inventory.consume(work.reservation());
            complete(key, work.task());
            for (RepairCommitObserver observer : commitObservers) {
                try {
                    observer.onRepairCommitted(key, work.task(), tick);
                } catch (RuntimeException failure) {
                    commitObserverFailures++;
                }
            }
            committed++;
        }
        return committed;
    }

    /**
     * Counts this tick's allocated cable overload, so a saturated temporary path can fail.
     *
     * @param allocation one ship's committed P5 allocation
     * @return cables newly marked as burned out
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public int observePowerOverload(PowerAllocationView allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return emergencyCables.map(system -> system.observeOverload(allocation)).orElse(0);
    }

    /** Removes due temporary cables through their normal physical topology path. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int expireEmergencyCables(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        return emergencyCables.map(system -> system.expire(tick)).orElse(0);
    }

    /** Whether the same physical target is still owed by a particular ship incarnation. */
    public boolean retained(ShipHandle ship, RepairTaskId id, RepairTarget target) {
        RepairTask task = tasks.get(id);
        return task != null && task.ship().equals(ship) && task.target().equals(target);
    }

    /** The current bounded work orders for one ship, suitable for tasks and station reports. */
    public List<RepairTask> tasks(ShipHandle ship) {
        Objects.requireNonNull(ship, "ship");
        return taskIdsByShip.getOrDefault(ship.ship(), new LinkedHashSet<>()).stream()
                .map(tasks::get)
                .filter(Objects::nonNull)
                .sorted(TASK_ORDER)
                .toList();
    }

    /** Finds the server-issued task at one physical cell for the currently equipped tool. */
    public Optional<RepairTask> taskAt(
            ShipHandle ship, BlockCell cell, dev.voidcraft.model.repair.RepairToolId tool) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(tool, "tool");
        return tasks(ship).stream()
                .filter(task -> task.recipe().tool().equals(tool))
                .filter(task -> cellOf(task.target()).equals(cell))
                .findFirst();
    }

    /** Interrupts all active actions of a disconnected or otherwise unavailable actor. */
    public int interruptActor(ActorKey actor, RepairFaultCode fault) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(fault, "fault");
        int interrupted = 0;
        for (RepairActionKey key : List.copyOf(active.keySet())) {
            if (!key.actor().equals(actor)) {
                continue;
            }
            ActiveRepair work = active.get(key);
            if (work != null) {
                interrupt(key, work, fault);
                interrupted++;
            }
        }
        return interrupted;
    }

    /** Interrupts all active actions before a server runtime stops. */
    public int interruptAll(RepairFaultCode fault) {
        Objects.requireNonNull(fault, "fault");
        int interrupted = 0;
        for (RepairActionKey key : List.copyOf(active.keySet())) {
            ActiveRepair work = active.get(key);
            if (work != null) {
                interrupt(key, work, fault);
                interrupted++;
            }
        }
        return interrupted;
    }

    /** Maps retained server work orders onto the existing bounded damage-control task surface. */
    @Override
    public List<DamageControlTask> damageControlTasks(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return taskIdsByShip.getOrDefault(ship, new LinkedHashSet<>()).stream()
                .map(tasks::get)
                .filter(Objects::nonNull)
                .sorted(TASK_ORDER)
                .map(this::toDamageControlTask)
                .toList();
    }

    @Override
    public long taskVersion(ShipKey ship) {
        return taskVersions.getOrDefault(Objects.requireNonNull(ship, "ship"), 0L);
    }

    /** Returns dirty immutable snapshots for persistence after P10. */
    public List<RepairShipSnapshot> snapshotDirty() {
        return dirtyShips.stream().sorted(Comparator.comparingLong(ShipKey::value)).map(this::snapshot).toList();
    }

    /** Acknowledges only snapshots that still describe the current durable repair state. */
    public void acknowledge(List<RepairShipSnapshot> snapshots) {
        Objects.requireNonNull(snapshots, "snapshots");
        for (RepairShipSnapshot snapshot : snapshots) {
            if (snapshot.equals(snapshot(snapshot.ship()))) {
                dirtyShips.remove(snapshot.ship());
            }
        }
    }

    /** Returns retired logical ships whose retained repair files must be deleted. */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retiredShips);
    }

    /** Acknowledges deletion of retained repair state for retired ships. */
    public void acknowledgeRetired(Set<ShipKey> retired) {
        Objects.requireNonNull(retired, "retired");
        retiredShips.removeAll(retired);
    }

    /** Reserves restored task identities before this runtime can issue a new work order. */
    public void reserveTaskIdsThrough(RepairTaskId lastIssued) {
        Objects.requireNonNull(lastIssued, "lastIssued");
        nextTaskId = Math.max(nextTaskId, Math.addExact(lastIssued.value(), 1L));
    }

    /** Restores one logical ship's work orders against its current active incarnation. */
    public void installSnapshot(ShipHandle ship, RepairShipSnapshot snapshot) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(snapshot, "snapshot");
        if (!snapshot.ship().equals(ship.ship())) {
            throw new IllegalArgumentException("repair snapshot ship does not match active handle");
        }
        if (installedShips.contains(ship.ship()) || taskIdsByShip.containsKey(ship.ship())) {
            throw new IllegalStateException("repair tasks already installed for ship " + ship.ship());
        }
        if (snapshot.tasks().size() > tuning.maxTasksPerShip()) {
            throw new IllegalArgumentException("repair snapshot exceeds configured task limit");
        }
        Map<TaskFingerprint, RepairTaskPersistEntry> uniqueTargets = new LinkedHashMap<>();
        long restoredNextTaskId = nextTaskId;
        for (RepairTaskPersistEntry entry : snapshot.tasks()) {
            if (!compatible(entry.kind(), entry.target())) {
                throw new IllegalArgumentException("repair snapshot contains an incompatible target");
            }
            if (tasks.containsKey(entry.id())) {
                throw new IllegalArgumentException("repair snapshot reuses task id " + entry.id());
            }
            if (uniqueTargets.put(TaskFingerprint.of(ship.ship(), entry.kind(), entry.target()), entry) != null) {
                throw new IllegalArgumentException("repair snapshot contains duplicate task target");
            }
            restoredNextTaskId = Math.max(restoredNextTaskId, Math.addExact(entry.id().value(), 1L));
        }
        LinkedHashSet<RepairTaskId> ids = new LinkedHashSet<>();
        for (RepairTaskPersistEntry entry : snapshot.tasks()) {
            RepairTask task = new RepairTask(
                    entry.id(),
                    ship,
                    entry.kind(),
                    entry.target(),
                    entry.recipe(),
                    entry.replacement(),
                    entry.causeRef());
            tasks.put(task.id(), task);
            ids.add(task.id());
            taskByTarget.put(TaskFingerprint.of(ship.ship(), task.kind(), task.target()), task.id());
            index(task);
        }
        if (!ids.isEmpty()) {
            taskIdsByShip.put(ship.ship(), ids);
        }
        nextTaskId = restoredNextTaskId;
        taskVersions.put(ship.ship(), snapshot.version());
        heldCells.remove(ship.ship());
        dirtyShips.remove(ship.ship());
        retiredShips.remove(ship.ship());
        installedShips.add(ship.ship());
    }

    /** The current immutable result for a replayed, completed, or interrupted action. */
    public Optional<RepairResult> resultOf(RepairActionKey key) {
        Objects.requireNonNull(key, "key");
        ActiveRepair work = active.get(key);
        return work == null ? Optional.ofNullable(results.get(key)) : Optional.of(work.status());
    }

    /** Schedules repair work from a completed damage transaction; it performs no mutation here. */
    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        Set<BlockCell> destroyed = plan.integrityChanges().stream()
                .filter(BlockIntegrityChange::destroyed)
                .map(BlockIntegrityChange::cell)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        Map<BlockCell, ComponentKey> struck = new LinkedHashMap<>();
        for (ComponentStrike strike : plan.componentStrikes()) {
            struck.putIfAbsent(strike.cell(), strike.key());
        }
        for (BlockIntegrityChange change : plan.integrityChanges()) {
            if (change.destroyed()) {
                report(
                        plan.ship(),
                        kindFor(change.type()),
                        new RepairTarget.Block(change.cell()),
                        change.type(),
                        componentAt(plan.ship().ship(), change.cell(), struck.get(change.cell())),
                        plan.causeRef(),
                        tick);
            }
        }
        for (ComponentStrike strike : plan.componentStrikes()) {
            if (!destroyed.contains(strike.cell())
                    && strike.healthAfter().current() < strike.healthBefore().current()) {
                components.get(strike.key(), plan.ship().ship()).value().ifPresent(record -> report(
                        plan.ship(),
                        RepairKind.COMPONENT,
                        new RepairTarget.Component(record.key(), record.revision(), record.placement().cell()),
                        plan.causeRef(),
                        tick));
                if (coolant.filter(port -> port.needsRepair(plan.ship(), strike.key())).isPresent()) {
                    components.get(strike.key(), plan.ship().ship()).value().ifPresent(record -> report(
                            plan.ship(),
                            RepairKind.COOLANT_PATH,
                            new RepairTarget.Component(record.key(), record.revision(), record.placement().cell()),
                            plan.causeRef(),
                            tick));
                }
            }
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        if (transition.to() == ShipLifecycleState.ACTIVE) {
            handles.put(ship, transition.after());
        } else {
            handles.remove(ship);
        }
        for (RepairActionKey action : List.copyOf(active.keySet())) {
            ActiveRepair work = active.get(action);
            if (work != null && work.task().ship().ship().equals(ship)) {
                interrupt(action, work, RepairFaultCode.SHIP_UNAVAILABLE);
            }
        }
        if (transition.to() != ShipLifecycleState.RETIRED) {
            for (RepairTaskId id : taskIdsByShip.getOrDefault(ship, new LinkedHashSet<>())) {
                RepairTask task = tasks.get(id);
                if (task != null) {
                    tasks.put(
                            id,
                            new RepairTask(
                                    task.id(),
                                    transition.after(),
                                    task.kind(),
                                    task.target(),
                                    task.recipe(),
                                    task.replacement(),
                                    task.causeRef()));
                }
            }
            return;
        }
        for (RepairTaskId id : List.copyOf(taskIdsByShip.getOrDefault(ship, new LinkedHashSet<>()))) {
            discard(id);
        }
        taskVersions.remove(ship);
        dirtyShips.remove(ship);
        retiredShips.add(ship);
    }

    private Optional<RepairFaultCode> targetFault(RepairTask task) {
        if (task.target() instanceof RepairTarget.Block block) {
            if (task.kind() == RepairKind.SUPPRESS_HAZARD) {
                return hazards.filter(port -> port.activeAt(task.ship().ship(), block.cell()))
                        .isPresent() ? Optional.empty() : Optional.of(RepairFaultCode.TARGET_NOT_REPAIRABLE);
            }
            var sampled = blocks.sample(task.ship(), block.cell());
            if (!sampled.isAvailable()) {
                return Optional.of(RepairFaultCode.SHIP_UNAVAILABLE);
            }
            if (task.kind() == RepairKind.MAINTAIN_EMERGENCY_CABLE) {
                return emergencyCables.filter(system -> system.contains(task.ship(), block.cell())).isPresent()
                                && sampled.orElseThrow().type().equals(new BlockTypeId("voidcraft", "emergency_cable"))
                        ? Optional.empty()
                        : Optional.of(RepairFaultCode.STALE_TARGET);
            }
            if (task.kind() == RepairKind.EMERGENCY_CABLE && emergencyCables.isEmpty()) {
                return Optional.of(RepairFaultCode.TARGET_NOT_REPAIRABLE);
            }
            if (task.kind() == RepairKind.EMERGENCY_CABLE
                    && !emergencyCables.orElseThrow().canInstall(task.ship(), block.cell())) {
                return Optional.of(RepairFaultCode.TARGET_NOT_REPAIRABLE);
            }
            return canReplaceDamage(task, sampled.orElseThrow().type())
                    ? Optional.empty()
                    : Optional.of(RepairFaultCode.STALE_TARGET);
        }
        RepairTarget.Component target = (RepairTarget.Component) task.target();
        Optional<ComponentRecord> record = components.get(target.key(), task.ship().ship()).value();
        if (record.isEmpty()) {
            return Optional.of(RepairFaultCode.STALE_TARGET);
        }
        ComponentRecord current = record.get();
        // Identity and place, not revision: a damaged beam mount's heat, a thruster's power share and
        // a reactor's state rewrite the record every few ticks, and a fence on the revision made
        // such a component unrepairable. A component replaced in its cell has a new key; one hit
        // again mid-repair is refused at commit by the health fence (ActiveRepair#startHealth).
        if (!current.placement().cell().equals(target.cell())) {
            return Optional.of(RepairFaultCode.STALE_TARGET);
        }
        // Registered components can be repaired directly. A destroyed record can also be a
        // placeholder for a lost block, and a rebuild always supersedes component work.
        if (task.kind() == RepairKind.COMPONENT) {
            if (current.operatingState() == ComponentOperatingState.DESTROYED) {
                Optional<RepairFaultCode> fault = componentFault(task.ship(), current);
                if (fault.isPresent()) {
                    return fault;
                }
            } else if (covered(task.ship().ship(), current)) {
                return Optional.of(RepairFaultCode.STALE_TARGET);
            }
        }
        if (task.kind() == RepairKind.COOLANT_PATH) {
            return coolant.filter(port -> port.needsRepair(task.ship(), current.key())).isPresent()
                    ? Optional.empty()
                    : Optional.of(RepairFaultCode.TARGET_NOT_REPAIRABLE);
        }
        return current.health().current() < current.health().maximum()
                        || current.operatingState() != ComponentOperatingState.OPERATIONAL
                ? Optional.empty()
                : Optional.of(RepairFaultCode.TARGET_NOT_REPAIRABLE);
    }

    private boolean commitPhysical(RepairTask task, TickStamp tick) {
        if (task.target() instanceof RepairTarget.Block block) {
            if (task.kind() == RepairKind.SUPPRESS_HAZARD) {
                return hazards.map(port -> port.suppress(task.ship().ship(), block.cell())).orElse(false);
            }
            if (task.kind() == RepairKind.MAINTAIN_EMERGENCY_CABLE) {
                return emergencyCables.map(system -> system.maintain(task.ship(), block.cell(), tick)).orElse(false);
            }
            BlockMutationPlan plan = new BlockMutationPlan(
                    task.ship(),
                    nextPlanId(),
                    List.of(new BlockMutation.SetBlock(block.cell(), task.replacement())));
            if (!blocks.commit(plan).isAvailable()) {
                return false;
            }
            clearDestroyedComponentAt(task, block.cell(), tick);
            return task.kind() != RepairKind.EMERGENCY_CABLE
                    || emergencyCables.map(system -> system.install(task.ship(), block.cell(), tick)).orElse(false);
        }
        RepairTarget.Component target = (RepairTarget.Component) task.target();
        Optional<ComponentRecord> record = components.get(target.key(), task.ship().ship()).value();
        if (record.isEmpty()) {
            return false;
        }
        ComponentRecord current = record.get();
        if (task.kind() == RepairKind.COOLANT_PATH) {
            return coolant.map(port -> port.repair(task.ship(), current.key(), tick)).orElse(false);
        }
        ComponentHealth restored = current.health().withCurrent(current.health().maximum());
        return components.update(
                        current.key(),
                        task.ship().ship(),
                        current.revision(),
                        restored,
                        ComponentOperatingState.OPERATIONAL,
                        current.extension(),
                        ComponentCause.REPAIR,
                        tick)
                .isAvailable();
    }

    /**
     * Drops the destroyed component a committed hit left standing at a cell this repair refilled.
     *
     * <p>A destroyed block and its component part company on the way in: {@code DamageEngine}
     * commits the block through {@code commitWithoutStructureNotification} — deliberately, so a
     * transaction that may still roll back never publishes blocks it is about to restore — and
     * marks the component {@code DESTROYED} through a revision-fenced update rather than removing
     * it. Discovery therefore never hears that the cell emptied, and the record survives the hit.
     *
     * <p>Putting the block back is then not enough on its own. The stale record still occupies the
     * cell, so discovery has nothing to author and the restored block conducts nothing: before this
     * ran, a severed conduit repaired through the production path left its consumer dark forever.
     * Removing the destroyed record hands the cell back to the ordinary discovery path, which
     * re-authors it from the block that is now really there — which also means a cell refilled with
     * a <em>different</em> block, an emergency cable over a lost conduit, is authored as what it
     * now is rather than as what it used to be.
     *
     * <p>Only a {@code DESTROYED} record is touched. A merely damaged component is the
     * {@code COMPONENT} family's work and keeps its identity, its extension, and its history.
     */
    private void clearDestroyedComponentAt(RepairTask task, BlockCell cell, TickStamp tick) {
        var found = components.inRegion(task.ship().ship(), BlockRegion.of(cell));
        if (!found.isAvailable()) {
            return;
        }
        for (ComponentRecord record : found.orElseThrow()) {
            if (record.placement().cell().equals(cell)
                    && record.operatingState() == ComponentOperatingState.DESTROYED) {
                components.remove(record.key(), task.ship().ship(), record.revision(),
                        ComponentCause.REPAIR, tick);
            }
        }
    }

    private void interrupt(RepairActionKey key, ActiveRepair work, RepairFaultCode fault) {
        inventory.refund(work.reservation());
        active.remove(key);
        activeByTask.remove(work.task().id());
        remember(RepairResult.interrupted(key, work.task().id(), fault));
    }

    private void complete(RepairActionKey key, RepairTask task) {
        active.remove(key);
        activeByTask.remove(task.id());
        tasks.remove(task.id());
        unindex(task);
        taskIdsByShip.computeIfPresent(task.ship().ship(), (ship, ids) -> {
            ids.remove(task.id());
            return ids.isEmpty() ? null : ids;
        });
        taskByTarget.remove(TaskFingerprint.of(task.ship().ship(), task.kind(), task.target()));
        bumpTaskVersion(task.ship().ship());
        remember(RepairResult.completed(key, task.id()));
    }

    private void discard(RepairTaskId id) {
        RepairTask task = tasks.remove(id);
        if (task == null) {
            return;
        }
        unindex(task);
        taskIdsByShip.computeIfPresent(task.ship().ship(), (ship, ids) -> {
            ids.remove(task.id());
            return ids.isEmpty() ? null : ids;
        });
        taskByTarget.remove(TaskFingerprint.of(task.ship().ship(), task.kind(), task.target()));
        bumpTaskVersion(task.ship().ship());
    }

    private RepairResult remember(RepairResult result) {
        results.put(result.key(), result);
        while (results.size() > tuning.retainedResults()) {
            RepairActionKey oldest = results.keySet().iterator().next();
            results.remove(oldest);
        }
        return result;
    }

    private static boolean compatible(RepairKind kind, RepairTarget target) {
        boolean component = target instanceof RepairTarget.Component;
        return switch (kind) {
            case COMPONENT -> component;
            case COOLANT_PATH -> true;
            case HULL_SEAL, CONDUIT, CONSOLE, SUPPRESS_HAZARD, EMERGENCY_CABLE,
                    MAINTAIN_EMERGENCY_CABLE -> !component;
        };
    }

    private static RepairKind kindFor(BlockTypeId type) {
        return RepairMaterialCatalog.kindFor(type);
    }

    /**
     * The grade a task's cost follows: the repaired component's own grade for in-place work, the destroyed
     * component's grade for a rebuild of its block, nothing for plain structure.
     */
    private Optional<ComponentGrade> componentGrade(
            ShipKey ship, RepairTarget target, Optional<ComponentGrade> destroyedComponent) {
        if (target instanceof RepairTarget.Component component) {
            return components.get(component.key(), ship).value().map(ComponentRecord::grade);
        }
        return destroyedComponent;
    }

    /**
     * The grade of the component a destroyed cell held: the struck component when the plan names one, otherwise any
     * component still registered at that cell. A cell no component held is plain structure.
     */
    private Optional<ComponentGrade> componentAt(ShipKey ship, BlockCell cell, ComponentKey struck) {
        if (struck != null) {
            Optional<ComponentRecord> record = components.get(struck, ship).value();
            if (record.isPresent()) {
                return Optional.of(record.get().grade());
            }
        }
        return components.inRegion(ship, BlockRegion.of(cell)).value()
                .flatMap(records -> records.stream().findFirst())
                .map(ComponentRecord::grade);
    }

    private PlanId nextPlanId() {
        long value = planIds.getAsLong();
        if (value <= 0L) {
            throw new IllegalStateException("repair plan-id source must stay positive");
        }
        return new PlanId(value);
    }

    private BlockTypeId defaultReplacement(RepairKind kind) {
        return tuning.recipes().get(kind).replacement();
    }

    private DamageControlTask toDamageControlTask(RepairTask task) {
        BlockCell cell = cellOf(task.target());
        Optional<dev.voidcraft.model.component.ComponentKey> component =
                task.target() instanceof RepairTarget.Component value
                ? Optional.of(value.key())
                : Optional.empty();
        return new DamageControlTask(
                taskKind(task.kind()),
                cell,
                Optional.empty(),
                component,
                1.0,
                new DamageControlTaskContext(
                        DamageControlTaskContext.fit(task.causeRef()),
                        List.of("repair:" + task.kind().name().toLowerCase(java.util.Locale.ROOT)),
                        List.of("physical:reach"),
                        List.of(task.recipe().tool().toString()),
                        DamageControlTaskAccessibility.UNKNOWN,
                        "repair"));
    }

    private static DamageControlTaskKind taskKind(RepairKind kind) {
        return switch (kind) {
            case HULL_SEAL -> DamageControlTaskKind.REPAIR_HULL;
            case CONDUIT -> DamageControlTaskKind.REPAIR_CONDUIT;
            case COMPONENT -> DamageControlTaskKind.REPAIR_COMPONENT;
            case CONSOLE -> DamageControlTaskKind.REPAIR_CONSOLE;
            case COOLANT_PATH -> DamageControlTaskKind.REPAIR_COOLANT_PATH;
            case SUPPRESS_HAZARD -> DamageControlTaskKind.SUPPRESS_HAZARD;
            case EMERGENCY_CABLE, MAINTAIN_EMERGENCY_CABLE ->
                    DamageControlTaskKind.MAINTAIN_EMERGENCY_CABLE;
        };
    }

    private record HeldCells(long version, BlockRegion region) { }

    /**
     * Keeps the cells her block work is at resident (ADR-0030's fifth amendment): a backend keeps only two chunks round
     * a ship's blocks, and a destroyed end of a hull is beyond them once what was left of it is gone too. Every tick,
     * so that a hold never lapses while the work is owed; the region is worked out again only when her tasks change.
     */
    private void holdTaskCellsResident() {
        heldCells.keySet().retainAll(taskIdsByShip.keySet());
        for (Map.Entry<ShipKey, LinkedHashSet<RepairTaskId>> entry : taskIdsByShip.entrySet()) {
            ShipKey ship = entry.getKey();
            ShipHandle handle = handles.get(ship);
            if (handle == null) {
                continue;
            }
            long version = taskVersions.getOrDefault(ship, 0L);
            HeldCells held = heldCells.get(ship);
            if (held == null || held.version() != version) {
                held = new HeldCells(version, blockCellsOf(entry.getValue()));
                heldCells.put(ship, held);
            }
            if (held.region() != null) {
                blocks.holdResident(handle, held.region());
            }
        }
    }

    private BlockRegion blockCellsOf(Set<RepairTaskId> ids) {
        BlockCell min = null;
        BlockCell max = null;
        for (RepairTaskId id : ids) {
            RepairTask task = tasks.get(id);
            if (task == null || !(task.target() instanceof RepairTarget.Block block)) {
                continue;
            }
            BlockCell cell = block.cell();
            min = min == null ? cell : new BlockCell(Math.min(min.x(), cell.x()), Math.min(min.y(), cell.y()),
                    Math.min(min.z(), cell.z()));
            max = max == null ? cell : new BlockCell(Math.max(max.x(), cell.x()), Math.max(max.y(), cell.y()),
                    Math.max(max.z(), cell.z()));
        }
        return min == null ? null : BlockRegion.between(min, max);
    }

    private void bumpTaskVersion(ShipKey ship) {
        taskVersions.merge(ship, 1L, Math::addExact);
        dirtyShips.add(ship);
    }

    private RepairShipSnapshot snapshot(ShipKey ship) {
        List<RepairTaskPersistEntry> entries = taskIdsByShip.getOrDefault(ship, new LinkedHashSet<>()).stream()
                .map(tasks::get)
                .filter(Objects::nonNull)
                .sorted(TASK_ORDER)
                .map(task -> new RepairTaskPersistEntry(
                        task.id(), task.kind(), task.target(), task.recipe(), task.replacement(), task.causeRef()))
                .toList();
        return new RepairShipSnapshot(ship, taskVersions.getOrDefault(ship, 0L), entries);
    }

    private static BlockCell cellOf(RepairTarget target) {
        return target instanceof RepairTarget.Block block
                ? block.cell()
                : ((RepairTarget.Component) target).cell();
    }

    private record ActiveRepair(
            RepairTask task,
            RepairReservation reservation,
            int progressTicks,
            long lastValidatedTick,
            RepairResult status,
            int startHealth) {
    }

    /**
     * A component task's target health and state when work started, packed, or {@code -1} for a block
     * task: the fence a component repair commits against. A component another writer changed while it
     * was being worked on — hit again, or mended some other way — is a different job, and the crew's
     * work does not overwrite the newer state. Extension-only writes (heat, a power share) do not move
     * it, which is what the revision fence got wrong.
     */
    private int healthOf(RepairTask task) {
        if (task.target() instanceof RepairTarget.Component target && task.kind() == RepairKind.COMPONENT) {
            return components.get(target.key(), task.ship().ship()).value()
                    .map(record -> record.health().current() * ComponentOperatingState.values().length
                            + record.operatingState().ordinal())
                    .orElse(-1);
        }
        return -1;
    }

    private record TaskFingerprint(ShipKey ship, RepairKind kind, BlockCell cell, long componentKey) {

        private static TaskFingerprint of(ShipKey ship, RepairKind kind, RepairTarget target) {
            if (target instanceof RepairTarget.Block block) {
                return new TaskFingerprint(ship, kind, block.cell(), 0L);
            }
            RepairTarget.Component component = (RepairTarget.Component) target;
            return new TaskFingerprint(ship, kind, component.cell(), component.key().value());
        }
    }
}
