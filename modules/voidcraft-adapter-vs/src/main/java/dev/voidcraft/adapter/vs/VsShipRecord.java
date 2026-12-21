package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Voidcraft's own record of one Valkyrien Skies ship.
 *
 * <p>The engine's id is <b>held</b> here, not exposed. ADR-0006 D1 is explicit that a {@code ShipKey}
 * is not a Valkyrien Skies ship id even though the adapter will almost certainly derive it from one,
 * and ADR-0005 D4.8 permits keying per-ship state on the engine's id <i>behind the adapter</i>, so
 * that a release which changes the scheme is one adapter's problem. Issue #8's {@code
 * ShipIdentityRegistry} is what makes the {@code ShipKey} that key is derived from durable; this
 * record itself is still rebuilt at start-up on every boot, from whatever the registry resolves the
 * engine id to — a fresh key for a genuinely new ship, or the same key as last session for one the
 * registry has seen before.
 */
final class VsShipRecord {

    private final ShipKey key;
    private final long engineId;
    private final ShipPhysicsBridge bridge;
    private final AtomicLong collisionMotionGeneration = new AtomicLong(1);
    // Game thread only. An intervening teleport, replacement or authored edit breaks the interval.
    private long removalStart;
    private long removalEnd;
    private long collisionActiveAtNanos;


    private ShipHandle handle;
    private ShipLifecycleState state;
    private DimensionKey dimension;
    private boolean seenThisReconciliation;
    private TickStamp stateEnteredAt;
    private LifecycleReason lastTransitionReason;
    private final VsCapitalDragState capitalDrag;
    private LongOpenHashSet previousColumns = new LongOpenHashSet();
    private LongOpenHashSet currentColumns = new LongOpenHashSet();
    private long residencyTick = Long.MIN_VALUE;
    private int renewalWindow;
    private ShipPhysicsResidency.ChunkRect worldFootprint;
    private boolean worldFootprintOverBudget;
    private long worldFootprintBudgetEvents;
    private double worldFootprintLookahead = ShipPhysicsResidency.LOOKAHEAD_SECONDS;
    private boolean deletedThroughEngine;
    private Id transferOwner;
    private long transferStructureVersion;

    VsShipRecord(ShipKey key, long engineId, DimensionKey dimension, int ringCapacity, TickStamp tick) {
        this(key, engineId, dimension, ringCapacity, tick, VsCapitalDragState.forShip(key.toString()));
    }

    VsShipRecord(ShipKey key, long engineId, DimensionKey dimension, int ringCapacity, TickStamp tick,
            VsCapitalDragState capitalDrag) {
        this.key = Objects.requireNonNull(key, "key");
        this.engineId = engineId;
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.handle = new ShipHandle(key, ShipEpoch.INITIAL);
        this.capitalDrag = Objects.requireNonNull(capitalDrag, "capitalDrag");
        // The adapter publishes the real UNTRACKED -> DISCOVERED transition only after this record
        // is visible through both indexes. That event is what schedules the initial index build;
        // constructing the record directly in DISCOVERED would let a no-job publication gate pass.
        this.state = ShipLifecycleState.UNTRACKED;
        this.bridge = new ShipPhysicsBridge(handle, ringCapacity);
        this.stateEnteredAt = Objects.requireNonNull(tick, "tick");
        this.lastTransitionReason = LifecycleReason.APPEARED_IN_LOADED_SET;
    }

    ShipKey key() {
        return key;
    }

    long engineId() {
        return engineId;
    }

    ShipHandle handle() {
        return handle;
    }

    ShipLifecycleState state() {
        return state;
    }

    DimensionKey dimension() {
        return dimension;
    }

    AtomicLong collisionMotionGeneration() {
        return collisionMotionGeneration;
    }

    static boolean fieldPhase(BlockTypeId desired, boolean sameBlock) {
        return sameBlock && HullFieldTypes.BREACH_FIELD_BLOCK.equals(desired);
    }

    private long cutGeneration;
    private long cutBegan;
    private List<BlockCell> cutCells = List.of();

    List<BlockCell> removedFullCells(long generation, long capturedNanos) {
        return generation == cutGeneration && collisionMotionGeneration.get() == generation + 1
                && cutBegan - capturedNanos > 0 && onlyHullRemovalsSince(generation) ? cutCells : List.of();
    }

    void collisionEdit(boolean onlyFieldPhases, boolean damageRemoval) {
        collisionEdit(onlyFieldPhases, damageRemoval, 0, 0, List.of());
    }

    void collisionEdit(boolean onlyFieldPhases, boolean damageRemoval, long before, long began,
            List<BlockCell> fullCells) {
        // A phase update on the same field changes neither mass nor collision shape. Its
        // structure notification still goes out. Adding or losing the field changes VS mass.
        if (onlyFieldPhases && !damageRemoval) { return; }
        long generation = collisionMotionGeneration.incrementAndGet();
        cutCells = List.of();
        if (damageRemoval) {
            recordHullRemoval(generation);
            if (before == generation - 1 && !fullCells.isEmpty()) {
                cutGeneration = before;
                cutBegan = began;
                cutCells = List.copyOf(fullCells);
            }
        }
    }

    void recordHullRemoval(long generation) {
        if (removalEnd != generation - 1) {
            removalStart = generation - 1;
        }
        removalEnd = generation;
    }

    boolean onlyHullRemovalsSince(long generation) {
        return generation > 0 && generation >= removalStart && generation < removalEnd
                && removalEnd == collisionMotionGeneration.get();
    }

    long collisionActiveAtNanos() {
        return collisionActiveAtNanos;
    }

    ShipPhysicsBridge bridge() {
        return bridge;
    }

    // Compare membership, not just the count. A transfer or simultaneous loss
    // and rebuild can change every column without changing the number of them.
    void beginResidency(long tick) {
        var scratch = previousColumns;
        previousColumns = currentColumns;
        currentColumns = scratch;
        currentColumns.clear();
        // At 0.1x there can be ten native ticks between calls. Renew every phase
        // crossed since the last call, including across a change of scale. After
        // a missed period, counter wrap or transfer, reacquire the whole footprint.
        long elapsed = tick - residencyTick;
        if (residencyTick == Long.MIN_VALUE || tick < residencyTick
                || elapsed >= ShipPhysicsResidency.RENEW_PERIOD_TICKS) {
            elapsed = 0;
            previousColumns.clear();
            worldFootprint = null;
        }
        renewalWindow = (int) elapsed;
        residencyTick = tick;
    }

    boolean renewShipyard(int x, int z) {
        return newShipyardColumn(x, z) || ShipPhysicsResidency.renewsWithin(x, z, residencyTick, renewalWindow);
    }

    boolean renewWorld(int x, int z) {
        return worldFootprint == null || !worldFootprint.contains(x, z)
                || ShipPhysicsResidency.renewsWithin(x, z, residencyTick, renewalWindow);
    }

    boolean newShipyardColumn(int x, int z) {
        long column = ((long) x << 32) | (z & 0xffffffffL);
        currentColumns.add(column);
        return !previousColumns.contains(column);
    }

    /** @return the world chunks last ticketed for her physics, or null when none are (she is at rest) */
    ShipPhysicsResidency.ChunkRect worldFootprint() {
        return worldFootprint;
    }

    void worldFootprint(ShipPhysicsResidency.ChunkRect footprint) {
        worldFootprint = footprint;
    }

    /** @return whether her last footprint was over the cap, so its look-ahead was shortened (Issue #513) */
    boolean worldFootprintOverBudget() {
        return worldFootprintOverBudget;
    }

    /** @return how many times her footprint has gone over the cap */
    long worldFootprintBudgetEvents() {
        return worldFootprintBudgetEvents;
    }

    /** @return the look-ahead her last footprint was given, in seconds */
    double worldFootprintLookahead() {
        return worldFootprintLookahead;
    }

    /** Records the footprint's fit to the cap, counting each time she goes over it. */
    void worldFootprintBudget(ShipPhysicsResidency.Fitted fitted) {
        if (fitted.overBudget() && !worldFootprintOverBudget) {
            worldFootprintBudgetEvents++;
        }
        worldFootprintOverBudget = fitted.overBudget();
        worldFootprintLookahead = fitted.lookaheadSeconds();
    }

    /** @return ADR-0082's state for this ship: her aerodynamics, and the drain of the queue they leave behind */
    VsCapitalDragState capitalDrag() {
        return capitalDrag;
    }


    /**
     * How many results the backend has produced for the <b>current</b> incarnation.
     *
     * <p>Read from the incarnation rather than held here. A counter owned by the ship had to be
     * reset beside the fence, and a physics thread that passed the fence check and then stalled
     * could increment after the reset ΓÇö leaving a new incarnation with a count of one and the
     * "never reported on" guard passing a frame early. A counter owned by the incarnation starts at
     * zero by construction. ADR-0002's rule R4 asks for exactly that: the watermark clears on every
     * departure from ACTIVE.
     */
    long observedPhysTicks() {
        return bridge.incarnation().physTickIndex().get();
    }

    /** P0 observation: an external dimension change invalidates the incarnation before later phases see it. */
    Optional<ShipLifecycleTransition> observeDimension(DimensionKey next, TickStamp tick) {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(tick, "tick");
        if (dimension.equals(next)) { return Optional.empty(); }
        Optional<ShipLifecycleTransition> changed = Optional.empty();
        if (!transferOwned() && state != ShipLifecycleState.MISSING && state != ShipLifecycleState.RETIRED) {
            ShipLifecycleState target = state == ShipLifecycleState.QUIESCING
                    || state == ShipLifecycleState.RECONCILING
                    ? ShipLifecycleState.MISSING : ShipLifecycleState.RECONCILING;
            changed = Optional.of(transitionTo(target, LifecycleReason.DIMENSION_CHANGED, tick));
        }
        residencyTick = Long.MIN_VALUE;
        dimension = next;
        return changed;
    }

    /** Held even when the native loaded set momentarily omits a ship or a normal lifecycle deadline elapses. */
    boolean transferOwned() { return transferOwner != null; }

    boolean ownsTransfer(Id id, ShipHandle expected) {
        return transferOwner != null && transferOwner.equals(id) && handle.equals(expected)
                && state == ShipLifecycleState.RECONCILING;
    }

    long transferStructureVersion() { return transferStructureVersion; }

    void transferCellChanged() { transferStructureVersion = Math.incrementExact(transferStructureVersion); }

    ShipLifecycleTransition fenceTransfer(Id request, ShipHandle expected, ShipEpoch minimumEpoch, TickStamp tick) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(minimumEpoch, "minimumEpoch");
        if (!handle.equals(expected) || transferOwned()
                || state != ShipLifecycleState.ACTIVE && state != ShipLifecycleState.DISCOVERED) {
            throw new IllegalStateException("transfer fence requires the current available incarnation");
        }
        ShipLifecycleTransition transition = transitionToAtLeast(ShipLifecycleState.RECONCILING,
                LifecycleReason.DIMENSION_CHANGED, tick, minimumEpoch);
        transferOwner = request;
        return transition;
    }

    Optional<ShipLifecycleTransition> resumeTransfer(Id request, ShipHandle expected, DimensionKey destination,
            boolean indexesPublished, TickStamp tick) {
        if (!Objects.equals(transferOwner, request) || transferOwner == null || !handle.equals(expected)
                || !dimension.equals(destination) || state != ShipLifecycleState.RECONCILING) {
            throw new IllegalStateException("transfer resume does not own this fenced incarnation and dimension");
        }
        if (!indexesPublished) { return Optional.empty(); }
        ShipLifecycleTransition transition = transitionTo(ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, tick);
        transferOwner = null;
        return Optional.of(transition);
    }

    boolean seenThisReconciliation() {
        return seenThisReconciliation;
    }

    /** The tick this record entered its current {@link #state()}. */
    TickStamp stateEnteredAt() {
        return stateEnteredAt;
    }

    /** Why this record last moved — Issue #8's diagnostic surface, read by {@code VsShipAdapter}. */
    LifecycleReason lastTransitionReason() {
        return lastTransitionReason;
    }

    /** @return whether Voidcraft deleted this ship and the engine confirmed it gone (Issue #315) */
    boolean deletedThroughEngine() {
        return deletedThroughEngine;
    }

    /** Records that Voidcraft deleted this ship and the engine confirmed it holds her nowhere (Issue #315). */
    void markDeletedThroughEngine() {
        deletedThroughEngine = true;
    }

    void markUnseen() {
        seenThisReconciliation = false;
    }

    void markSeen() {
        seenThisReconciliation = true;
    }

    /**
     * Advances the lifecycle, bumping the epoch and re-pointing the bridge as one operation.
     *
     * @return the transition, so the caller can publish it to listeners in the phase it belongs to
     */
    ShipLifecycleTransition transitionTo(ShipLifecycleState target, LifecycleReason reason, TickStamp tick) {
        return transitionToAtLeast(target, reason, tick, handle.epoch());
    }

    private ShipLifecycleTransition transitionToAtLeast(ShipLifecycleState target, LifecycleReason reason,
            TickStamp tick, ShipEpoch minimumEpoch) {
        ShipHandle before = handle;
        ShipEpoch afterEpoch = new ShipEpoch(Math.max(before.epoch().next().value(), minimumEpoch.value()));
        ShipHandle after = new ShipHandle(key, afterEpoch);
        ShipLifecycleTransition transition =
                new ShipLifecycleTransition(before, after, state, target, reason, tick);
        handle = after;
        removalStart = 0;
        removalEnd = 0;
        state = target;
        stateEnteredAt = tick;
        lastTransitionReason = reason;
        if (target == ShipLifecycleState.ACTIVE) {
            collisionActiveAtNanos = System.nanoTime();
        }
        // Every transition ends an incarnation, so the bridge is re-pointed on every one of them.
        // A physics listener still holding the previous incarnation keeps writing into a ring
        // nothing drains, which is what makes a late frame harmless without joining its thread.
        bridge.fence(after);
        return transition;
    }
}
