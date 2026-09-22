package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Regression coverage for bounded door projection queueing and lifecycle invalidation. */
class AtmosphereDoorProjectionQueueTest {

    private static final ShipKey SHIP = new ShipKey(128L);
    private static final ShipKey OTHER_SHIP = new ShipKey(129L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    @Test
    @DisplayName("a relocation clears the old cell and projects the new committed state")
    void relocationQueuesBothCells() {
        AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
        ComponentRecord before = door(1L, SHIP, new BlockCell(1, 2, 3), false, 1L);
        ComponentRecord after = door(1L, SHIP, new BlockCell(4, 5, 6), true, 2L);

        queue.onComponentEvent(new ComponentEvent.Updated(
                before, after, new TickStamp(2L), ComponentCause.REVALIDATION));

        assertEquals(
                java.util.Map.of(
                        before.placement().cell(), false,
                        after.placement().cell(), true),
                queue.targets(SHIP, List.of()));
    }

    @Test
    @DisplayName("ordinary events stay cell-local even when more door records exist")
    void ordinaryEventDoesNotScanFullRecordList() {
        AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
        ComponentRecord changed = door(1L, SHIP, new BlockCell(1, 2, 3), true, 2L);
        ComponentRecord unrelated = door(2L, SHIP, new BlockCell(7, 8, 9), false, 1L);

        queue.onComponentEvent(new ComponentEvent.Updated(
                door(1L, SHIP, changed.placement().cell(), false, 1L),
                changed,
                new TickStamp(2L),
                ComponentCause.EXPLICIT_MUTATION));

        assertEquals(java.util.Map.of(changed.placement().cell(), true),
                queue.targets(SHIP, List.of(unrelated)));
        assertFalse(queue.requiresFull(SHIP));
    }

    @Test
    @DisplayName("a removed door is closed before its component disappears")
    void removalQueuesClosedState() {
        AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
        ComponentRecord removed = door(1L, SHIP, new BlockCell(1, 2, 3), true, 2L);

        queue.onComponentEvent(new ComponentEvent.Removed(
                removed, new TickStamp(3L), ComponentCause.DISCOVERY));

        assertEquals(java.util.Map.of(removed.placement().cell(), false),
                queue.targets(SHIP, List.of()));
    }

    @Test
    @DisplayName("a new lifecycle epoch discards stale cells and admits one fresh full scan")
    void newEpochDiscardsStalePendingCells() {
        AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
        ComponentRecord stale = door(1L, SHIP, new BlockCell(1, 2, 3), true, 2L);
        queue.onComponentEvent(new ComponentEvent.Registered(
                stale, new TickStamp(2L), ComponentCause.DISCOVERY));

        ShipHandle before = new ShipHandle(SHIP, new ShipEpoch(1L));
        ShipHandle after = new ShipHandle(SHIP, new ShipEpoch(2L));
        queue.onLifecycleTransition(new ShipLifecycleTransition(
                before,
                after,
                ShipLifecycleState.SUSPENDED,
                ShipLifecycleState.DISCOVERED,
                LifecycleReason.STRUCTURE_LOCATED,
                new TickStamp(3L)));

        assertTrue(queue.requiresFull(SHIP));
        assertEquals(java.util.Map.of(), queue.targets(SHIP, List.of()));
        queue.complete(SHIP);
        assertTrue(queue.isEmpty());
    }

    @Test
    @DisplayName("ownership transfer clears the old owner and queues the new owner")
    void ownershipTransferQueuesBothOwners() {
        AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
        ComponentRecord before = door(1L, SHIP, new BlockCell(1, 2, 3), true, 1L);
        ComponentRecord after = door(1L, OTHER_SHIP, new BlockCell(4, 5, 6), true, 2L);

        queue.onComponentEvent(new ComponentEvent.OwnershipTransferred(
                before, after, new TickStamp(2L), ComponentCause.OWNERSHIP_RECONCILIATION));

        assertEquals(java.util.Map.of(before.placement().cell(), false),
                queue.targets(SHIP, List.of()));
        assertEquals(java.util.Map.of(after.placement().cell(), true),
                queue.targets(OTHER_SHIP, List.of()));
    }

    private static ComponentRecord door(
            long key, ShipKey ship, BlockCell cell, boolean open, long revision) {
        return new ComponentRecord(
                new ComponentKey(key),
                ship,
                AtmosphereTypes.DOOR,
                ComponentOrigin.PHYSICAL,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                new ComponentRevision(revision),
                Optional.of(open
                        ? new DoorExtension(true, dev.voidcraft.model.atmosphere.DoorControlMode.MANUAL_OPEN)
                        : DoorExtension.CLOSED),
                new TickStamp(revision),
                ComponentCause.FIXTURE);
    }
}
