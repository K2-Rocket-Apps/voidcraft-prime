package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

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


    private ShipHandle handle;
    private ShipLifecycleState state;
    private DimensionKey dimension;
    private boolean seenThisReconciliation;
    private TickStamp stateEnteredAt;
    private LifecycleReason lastTransitionReason;
    private final VsCapitalDragState capitalDrag;
    private int activeChunkCount = -1;
    private ShipPhysicsResidency.ChunkRect worldFootprint;
    private boolean worldFootprintRefused;
    private boolean deletedThroughEngine;

    VsShipRecord(ShipKey key, long engineId, DimensionKey dimension, int ringCapacity, TickStamp tick) {
        this.key = Objects.requireNonNull(key, "key");
        this.engineId = engineId;
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.handle = new ShipHandle(key, ShipEpoch.INITIAL);
        this.capitalDrag = VsCapitalDragState.forShip(key.toString());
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

    ShipPhysicsBridge bridge() {
        return bridge;
    }

    /** @return how many shipyard chunks the engine last reported her blocks in, -1 before the first */
    int activeChunkCount() {
        return activeChunkCount;
    }

    void activeChunkCount(int count) {
        activeChunkCount = count;
    }

    /** @return the world chunks last ticketed for her physics, or null when none are (she is at rest) */
    ShipPhysicsResidency.ChunkRect worldFootprint() {
        return worldFootprint;
    }

    void worldFootprint(ShipPhysicsResidency.ChunkRect footprint) {
        worldFootprint = footprint;
    }

    /** @return whether a footprint too large to ticket has already been reported for her */
    boolean worldFootprintRefused() {
        return worldFootprintRefused;
    }

    void markWorldFootprintRefused() {
        worldFootprintRefused = true;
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

    void dimension(DimensionKey next) {
        this.dimension = Objects.requireNonNull(next, "next");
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
        ShipHandle before = handle;
        ShipHandle after = new ShipHandle(key, before.epoch().next());
        ShipLifecycleTransition transition =
                new ShipLifecycleTransition(before, after, state, target, reason, tick);
        handle = after;
        state = target;
        stateEnteredAt = tick;
        lastTransitionReason = reason;
        // Every transition ends an incarnation, so the bridge is re-pointed on every one of them.
        // A physics listener still holding the previous incarnation keeps writing into a ring
        // nothing drains, which is what makes a late frame harmless without joining its thread.
        bridge.fence(after);
        return transition;
    }
}
