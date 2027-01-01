package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.hull.ShipNumberBlock;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import org.junit.jupiter.api.Test;

final class WorldShipNumbersTest {

    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");

    private static ShipIdentityRecord ship(long number, long key) {
        return new ShipIdentityRecord(new ShipKey(key), number, WORLD);
    }

    @Test
    void aHigherForeignBlockDoesNotAdvanceEitherLocalCounter() {
        var local = new ShipNumberBlock(7);
        var foreign = new ShipNumberBlock(12000);
        var guest = ship(foreign.first() + 50, foreign.first() + 17);
        var saved = new ShipIdentitySnapshot.ForWorld(local, List.of(guest), local.first(), local.first() + 9, 4);
        var registry = ShipIdentityRegistry.forWorld(saved);
        assertEquals(guest.key(), registry.resolve(guest.engineId()));
        assertEquals(guest.engineId(), registry.engineIdOf(guest.key()).orElseThrow().longValue());
        assertThrows(IllegalArgumentException.class, () -> registry.resolve(guest.engineId() + 1));
        assertEquals(saved, registry.snapshot(List.of(guest), 4));
        var own = registry.allocate(WORLD);
        assertEquals(local.first(), own.key().value());
        assertEquals(local.first() + 9, own.engineId());
        assertEquals(own.key(), registry.resolve(own.engineId()));
        var next = registry.snapshot(List.of(guest, own), 5);
        var after = ShipIdentityRegistry.forWorld(next);
        assertEquals(guest.key(), after.resolve(guest.engineId()));
        assertEquals(own.key(), after.resolve(own.engineId()));
        assertEquals(5, next.admissionCursor());
        assertEquals(ship(own.engineId() + 1, own.key().value() + 1), after.allocate(WORLD));
    }

    @Test
    void pruningTheLastLocalHullCannotReuseItsNumberAfterReload() {
        var block = new ShipNumberBlock(0);
        var old = ship(917, 12);
        var snapshot = new ShipIdentitySnapshot.ForWorld(block, List.of(old), 24, 998, 0);
        var registry = ShipIdentityRegistry.forWorld(snapshot);
        assertEquals(new ShipKey(12), registry.resolve(917));
        assertEquals(ship(998, 24), registry.allocate(WORLD));
        var pruned = registry.snapshot(List.of(), 0);
        assertEquals(ship(999, 25), ShipIdentityRegistry.forWorld(pruned).allocate(WORLD));
        assertThrows(IllegalArgumentException.class, () -> registry.snapshot(List.of(ship(917, 24)), 0));
    }

    @Test
    void aForeignBindingCannotHideAnInvalidKeyOrLocalCounter() {
        var local = new ShipNumberBlock(3);
        var foreign = new ShipNumberBlock(4);
        for (var record : List.of(ship(local.first(), local.first()), ship(foreign.first(), local.first()),
                ship(local.first(), foreign.first()), ship(foreign.first(), 1L << 54), ship(1L << 54, 1))) {
            assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot.ForWorld(
                    local, List.of(record), local.first(), local.first(), 0));
        }
        var guest = ship(foreign.first(), foreign.first());
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot.ForWorld(local,
                List.of(guest, guest), local.first(), local.first(), 0));
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(List.of(guest), 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShipNumberBlock(-1));
        assertThrows(IllegalArgumentException.class, () -> new ShipNumberBlock(16384));
    }

    @Test
    void anExhaustedCounterCannotAllocateAVisitorAtTheNextPrefix() {
        var local = new ShipNumberBlock(5);
        var visitor = ship(local.limit(), local.limit() + 2);
        var saved = new ShipIdentitySnapshot.ForWorld(local, List.of(visitor), local.first(), local.limit(), 0);
        var registry = ShipIdentityRegistry.forWorld(saved);
        assertThrows(IllegalStateException.class, () -> registry.allocate(WORLD));
        assertEquals(visitor.key(), registry.resolve(visitor.engineId()));
        assertEquals(saved, registry.snapshot(List.of(visitor), 0));
    }

    @Test
    void theLastNumberCannotCarryIntoAnotherWorldOrOverflowADroneId() {
        var block = new ShipNumberBlock(16383);
        var last = (1L << 54) - 1;
        var almostFull = new ShipIdentitySnapshot.ForWorld(block, List.of(), last, last, 0);
        var registry = ShipIdentityRegistry.forWorld(almostFull);
        var hull = registry.allocate(WORLD);
        assertEquals(ship(last, last), hull);
        assertTrue(Math.multiplyExact(hull.key().value(), 16) + 15 < 400_000_000_000_000_000L);
        assertEquals(hull.key(), DroneId.of(hull.key(), DroneId.SLOTS - 1).ship());
        var saved = registry.snapshot(List.of(hull), 0);
        var exhausted = ShipIdentityRegistry.forWorld(saved);
        assertThrows(IllegalStateException.class, () -> exhausted.allocate(WORLD));
        assertEquals(hull.key(), exhausted.resolve(last));
        assertEquals(saved, exhausted.snapshot(List.of(hull), 0));
    }
}
