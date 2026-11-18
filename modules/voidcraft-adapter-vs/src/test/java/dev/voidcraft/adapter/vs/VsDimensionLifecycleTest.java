package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VsDimensionLifecycleTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final DimensionKey SURFACE = new DimensionKey("minecraft", "overworld");
    private static final Id TRANSFER = new Id(new UUID(0, 39), 1);

    private static VsShipRecord discovered() {
        VsShipRecord record = new VsShipRecord(new ShipKey(39), 700, SPACE, 8, new TickStamp(0));
        record.transitionTo(ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
        return record;
    }

    private static VsShipRecord active() {
        VsShipRecord record = discovered();
        record.transitionTo(ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(2));
        return record;
    }

    @Test
    void externalDimensionChangeFencesTheActiveIncarnationInsteadOfReplacingOnlyItsDimension() {
        VsShipRecord record = active();
        ShipHandle before = record.handle();
        var physics = record.bridge().incarnation();
        var transition = record.observeDimension(SURFACE, new TickStamp(3)).orElseThrow();
        assertEquals(ShipLifecycleState.RECONCILING, record.state());
        assertEquals(LifecycleReason.DIMENSION_CHANGED, transition.reason());
        assertEquals(SURFACE, record.dimension());
        assertEquals(before.epoch().next(), record.handle().epoch());
        assertTrue(transition.runsLifecycleFence());
        assertFalse(record.state().acceptsCommands());
        assertFalse(record.state().acceptsPhysicsFrames());
        assertNotSame(physics, record.bridge().incarnation());
        physics.physTickIndex().incrementAndGet();
        assertEquals(0, record.observedPhysTicks(), "a late result belongs to the retired physics incarnation");
        assertTrue(record.observeDimension(SURFACE, new TickStamp(4)).isEmpty());
        assertFalse(record.transferOwned());
    }

    @Test
    void ownedMoveKeepsItsFenceUntilExplicitIndexPublicationAndResume() {
        VsShipRecord record = active();
        ShipHandle before = record.handle();
        var transition = record.fenceTransfer(TRANSFER, before, before.epoch(), new TickStamp(3));
        ShipHandle fenced = record.handle();
        assertTrue(transition.runsLifecycleFence());
        assertTrue(record.transferOwned());
        assertEquals(ShipLifecycleState.RECONCILING, record.state());
        assertTrue(record.observeDimension(SURFACE, new TickStamp(4)).isEmpty());
        assertEquals(fenced, record.handle(), "the native move must not invalidate its own outstanding fence");
        assertTrue(record.resumeTransfer(TRANSFER, fenced, SURFACE, false, new TickStamp(5)).isEmpty());
        assertTrue(record.transferOwned());
        assertFalse(record.state().acceptsCommands());
        var resumed = record.resumeTransfer(TRANSFER, fenced, SURFACE, true, new TickStamp(6)).orElseThrow();
        assertEquals(LifecycleReason.INDEX_BUILD_PUBLISHED, resumed.reason());
        assertEquals(ShipLifecycleState.ACTIVE, record.state());
        assertFalse(record.transferOwned());
        assertTrue(record.handle().supersedes(fenced));
    }

    @Test
    void restartFencesBeforeActivationAndAdoptsTheDurableEpochFloorInOneTransition() {
        VsShipRecord record = discovered();
        var oldPhysics = record.bridge().incarnation();
        var transition = record.fenceTransfer(TRANSFER, record.handle(), new ShipEpoch(900), new TickStamp(2));
        assertEquals(ShipLifecycleState.DISCOVERED, transition.from());
        assertEquals(ShipLifecycleState.RECONCILING, transition.to());
        assertEquals(new ShipEpoch(900), record.handle().epoch());
        assertFalse(record.state().acceptsCommands());
        assertNotSame(oldPhysics, record.bridge().incarnation());
        assertEquals(record.handle(), record.bridge().ship());
    }

    @Test
    void staleOrForeignTransferCannotFenceOrReactivateTheHull() {
        VsShipRecord record = active();
        ShipHandle before = record.handle();
        assertThrows(IllegalStateException.class, () -> record.fenceTransfer(TRANSFER,
                new ShipHandle(before.ship(), ShipEpoch.INITIAL), before.epoch(), new TickStamp(3)));
        record.fenceTransfer(TRANSFER, before, before.epoch(), new TickStamp(3));
        assertThrows(IllegalStateException.class, () -> record.resumeTransfer(new Id(TRANSFER.journal(), 2),
                record.handle(), SPACE, true, new TickStamp(4)));
        assertThrows(IllegalStateException.class, () -> record.resumeTransfer(TRANSFER,
                before, SPACE, true, new TickStamp(4)));
        assertThrows(IllegalStateException.class, () -> record.resumeTransfer(TRANSFER,
                record.handle(), SURFACE, true, new TickStamp(4)));
        assertEquals(ShipLifecycleState.RECONCILING, record.state());
        assertTrue(record.transferOwned());
    }
}
