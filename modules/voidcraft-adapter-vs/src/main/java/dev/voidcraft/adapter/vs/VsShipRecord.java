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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Voidcraft's own record of one Valkyrien Skies ship.
 *
 * <p>The engine's id is <b>held</b> here, not exposed. ADR-0006 D1 is explicit that a {@code ShipKey}
 * is not a Valkyrien Skies ship id even though the adapter will almost certainly derive it from one,
 * and ADR-0005 D4.8 permits keying per-ship state on the engine's id <i>behind the adapter</i>, so
 * that a release which changes the scheme is one adapter's problem. Issue #8 owns persisting the
 * mapping; until it does, this is in-memory and rebuilt at start-up, which is a limitation this
 * issue states rather than hides.
 */
final class VsShipRecord {

    private final ShipKey key;
    private final long engineId;
    private final ShipPhysicsBridge bridge;

    /**
     * How many physics callbacks this adapter has observed for this ship.
     *
     * <p>ADR-0006 D4 calls {@code physTickIndex} "the backend's own counter". Valkyrien Skies
     * publishes no such counter — {@code PhysTickEvent} carries a delta and nothing else — so this
     * is the adapter's count of the callbacks it was given. It serves ADR-0002's rules R4 and R5 for
     * reordering and replay <i>within this adapter's view</i>, and it cannot detect a backend that
     * renumbered its own stream, because there is no backend number to compare against. That is a
     * real limitation of the mapping rather than of the rules, and it is stated here rather than
     * left for a solver to discover.
     *
     * <p>Written by the physics thread, read by the game thread, so it is atomic rather than long.
     */
    private final AtomicLong observedPhysTicks = new AtomicLong();

    private ShipHandle handle;
    private ShipLifecycleState state;
    private DimensionKey dimension;
    private boolean seenThisReconciliation;

    VsShipRecord(ShipKey key, long engineId, DimensionKey dimension, int ringCapacity) {
        this.key = Objects.requireNonNull(key, "key");
        this.engineId = engineId;
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.handle = new ShipHandle(key, ShipEpoch.INITIAL);
        // A ship is DISCOVERED when it first appears, never ACTIVE: ADR-0002 D4 gates the promotion
        // on an index build actually publishing, and starting ACTIVE would be the fake success path
        // that gate exists to prevent.
        this.state = ShipLifecycleState.DISCOVERED;
        this.bridge = new ShipPhysicsBridge(handle, ringCapacity);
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

    /** The shared counter, published to the physics thread inside an immutable view. */
    AtomicLong physTickCounter() {
        return observedPhysTicks;
    }

    long observedPhysTicks() {
        return observedPhysTicks.get();
    }

    void dimension(DimensionKey next) {
        this.dimension = Objects.requireNonNull(next, "next");
    }

    boolean seenThisReconciliation() {
        return seenThisReconciliation;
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
        // The counter belongs to an incarnation, not to a ship. Letting it survive made the "never
        // reported on" gate in kinematicsOf one-shot: after any suspend-and-reload the count was
        // already non-zero, so a new incarnation that had produced nothing passed a guard whose
        // whole purpose is to refuse a physics view that has not happened.
        observedPhysTicks.set(0L);
        // Every transition ends an incarnation, so the bridge is re-pointed on every one of them.
        // A physics listener still holding the previous incarnation keeps writing into a ring
        // nothing drains, which is what makes a late frame harmless without joining its thread.
        bridge.fence(after);
        return transition;
    }
}
