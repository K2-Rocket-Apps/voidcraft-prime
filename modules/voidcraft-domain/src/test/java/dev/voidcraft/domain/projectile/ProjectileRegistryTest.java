package dev.voidcraft.domain.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProjectileRegistryTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private static ProjectileState torpedo(long keyValue, ShipKey owner, WorldPoint position) {
        return new ProjectileState(
                new ProjectileKey(keyValue),
                owner,
                new ComponentKey(1L),
                ProjectileTuning.torpedoDefaults(),
                Optional.empty(),
                position,
                WorldVector.ZERO,
                0,
                LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT,
                new TickStamp(0L),
                1L);
    }

    @Test
    @DisplayName("spawn returns the live record with the requested key")
    void spawnReturnsLiveRecord() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        ProjectileState state = torpedo(1L, ship, WorldPoint.ORIGIN);

        ProjectileRegistryResult<ProjectileState> result = registry.spawn(OVERWORLD, state);

        assertTrue(result.isAvailable());
        assertEquals(state, result.orElseThrow());
        assertEquals(1, registry.size());
    }

    @Test
    @DisplayName("a second spawn with the same key is refused as DUPLICATE_ID without mutating the first entry")
    void duplicateSpawnIsRefused() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        ProjectileState first = torpedo(1L, ship, WorldPoint.ORIGIN);
        ProjectileState duplicate = torpedo(1L, ship, new WorldPoint(99, 0, 0));

        registry.spawn(OVERWORLD, first);
        ProjectileRegistryResult<ProjectileState> result = registry.spawn(OVERWORLD, duplicate);

        assertFalse(result.isAvailable());
        assertEquals(ProjectileFaultCode.DUPLICATE_ID, result.fault().orElseThrow().code());
        assertEquals(1, registry.size());
        assertEquals(first, registry.get(first.key()).orElseThrow());
    }

    @Test
    @DisplayName("spawning past capacity is refused as CAPACITY_EXCEEDED and does not grow the registry")
    void spawnPastCapacityIsRefused() {
        ProjectileRegistry registry = new ProjectileRegistry(2);
        ShipKey ship = new ShipKey(1L);
        registry.spawn(OVERWORLD, torpedo(1L, ship, WorldPoint.ORIGIN));
        registry.spawn(OVERWORLD, torpedo(2L, ship, WorldPoint.ORIGIN));

        ProjectileRegistryResult<ProjectileState> result =
                registry.spawn(OVERWORLD, torpedo(3L, ship, WorldPoint.ORIGIN));

        assertFalse(result.isAvailable());
        assertEquals(ProjectileFaultCode.CAPACITY_EXCEEDED, result.fault().orElseThrow().code());
        assertEquals(2, registry.size());
        assertFalse(registry.get(new ProjectileKey(3L)).isAvailable());
    }

    @Test
    @DisplayName("update after a position change is reflected in a subsequent nearWorldPoint query")
    void updateMovesTheSpatialIndex() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        ProjectileState state = torpedo(1L, ship, WorldPoint.ORIGIN);
        registry.spawn(OVERWORLD, state);

        ProjectileState moved = state.withMotion(new WorldPoint(500, 0, 0), WorldVector.ZERO, 500);
        ProjectileRegistryResult<ProjectileState> updateResult = registry.update(OVERWORLD, moved);

        assertTrue(updateResult.isAvailable());
        ProjectileRegistryResult<List<ProjectileState>> nearOldPosition =
                registry.nearWorldPoint(OVERWORLD, WorldPoint.ORIGIN, 5.0, 10);
        ProjectileRegistryResult<List<ProjectileState>> nearNewPosition =
                registry.nearWorldPoint(OVERWORLD, new WorldPoint(500, 0, 0), 5.0, 10);

        assertTrue(nearOldPosition.isAvailable());
        assertTrue(nearOldPosition.orElseThrow().isEmpty());
        assertTrue(nearNewPosition.isAvailable());
        assertEquals(List.of(moved), nearNewPosition.orElseThrow());
    }

    @Test
    @DisplayName("update on an unknown key is refused as PROJECTILE_UNKNOWN")
    void updateUnknownKeyIsRefused() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        ProjectileState state = torpedo(1L, ship, WorldPoint.ORIGIN);

        ProjectileRegistryResult<ProjectileState> result = registry.update(OVERWORLD, state);

        assertFalse(result.isAvailable());
        assertEquals(ProjectileFaultCode.PROJECTILE_UNKNOWN, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("remove drops it from a subsequent get and from spatial queries")
    void removeDropsIdentityAndSpatialEntry() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        ProjectileState state = torpedo(1L, ship, WorldPoint.ORIGIN);
        registry.spawn(OVERWORLD, state);

        registry.remove(state.key());

        ProjectileRegistryResult<ProjectileState> getResult = registry.get(state.key());
        assertFalse(getResult.isAvailable());
        assertEquals(ProjectileFaultCode.PROJECTILE_UNKNOWN, getResult.fault().orElseThrow().code());

        ProjectileRegistryResult<List<ProjectileState>> near =
                registry.nearWorldPoint(OVERWORLD, WorldPoint.ORIGIN, 5.0, 10);
        assertTrue(near.isAvailable());
        assertTrue(near.orElseThrow().isEmpty());
        assertEquals(0, registry.size());
    }

    @Test
    @DisplayName("removing an unknown key is a no-op, not a throw")
    void removeUnknownKeyIsNoOp() {
        ProjectileRegistry registry = new ProjectileRegistry();
        registry.remove(new ProjectileKey(42L));
        assertEquals(0, registry.size());
    }

    @Test
    @DisplayName("remove cleans up the owning-ship secondary index, not just identity and spatial")
    void removeCleansUpOwningShipIndex() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        ProjectileState state = torpedo(1L, ship, WorldPoint.ORIGIN);
        registry.spawn(OVERWORLD, state);

        registry.remove(state.key());

        assertTrue(registry.ownedByShip(ship).isEmpty());
    }

    @Test
    @DisplayName("ownedByShip returns only that ship's projectiles when multiple ships have live projectiles")
    void ownedByShipFiltersByOwner() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey shipA = new ShipKey(1L);
        ShipKey shipB = new ShipKey(2L);
        ProjectileState fromA = torpedo(1L, shipA, WorldPoint.ORIGIN);
        ProjectileState fromB1 = torpedo(2L, shipB, new WorldPoint(10, 0, 0));
        ProjectileState fromB2 = torpedo(3L, shipB, new WorldPoint(20, 0, 0));
        registry.spawn(OVERWORLD, fromA);
        registry.spawn(OVERWORLD, fromB1);
        registry.spawn(OVERWORLD, fromB2);

        List<ProjectileState> ownedByA = registry.ownedByShip(shipA);
        List<ProjectileState> ownedByB = registry.ownedByShip(shipB);

        assertEquals(List.of(fromA), ownedByA);
        assertEquals(2, ownedByB.size());
        assertTrue(ownedByB.containsAll(List.of(fromB1, fromB2)));
    }

    @Test
    @DisplayName("allInDimension returns only the live projectiles in that dimension")
    void allInDimensionFiltersByDimension() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        DimensionKey theEnd = new DimensionKey("minecraft", "the_end");
        ProjectileState inOverworld = torpedo(1L, ship, WorldPoint.ORIGIN);
        ProjectileState inTheEnd = torpedo(2L, ship, WorldPoint.ORIGIN);
        registry.spawn(OVERWORLD, inOverworld);
        registry.spawn(theEnd, inTheEnd);

        assertEquals(List.of(inOverworld), registry.allInDimension(OVERWORLD));
        assertEquals(List.of(inTheEnd), registry.allInDimension(theEnd));
    }

    @Test
    @DisplayName("nearWorldPoint refuses REQUEST_TOO_LARGE rather than returning a truncated list")
    void nearWorldPointRefusesWhenMoreMatchesExistThanRequested() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        for (int i = 1; i <= 5; i++) {
            registry.spawn(OVERWORLD, torpedo(i, ship, new WorldPoint(i, 0, 0)));
        }

        ProjectileRegistryResult<List<ProjectileState>> result =
                registry.nearWorldPoint(OVERWORLD, WorldPoint.ORIGIN, 100.0, 3);

        assertFalse(result.isAvailable());
        assertEquals(ProjectileFaultCode.REQUEST_TOO_LARGE, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("nearWorldPoint succeeds when matches are within the requested bound")
    void nearWorldPointSucceedsWithinBound() {
        ProjectileRegistry registry = new ProjectileRegistry();
        ShipKey ship = new ShipKey(1L);
        registry.spawn(OVERWORLD, torpedo(1L, ship, new WorldPoint(1, 0, 0)));
        registry.spawn(OVERWORLD, torpedo(2L, ship, new WorldPoint(2, 0, 0)));

        ProjectileRegistryResult<List<ProjectileState>> result =
                registry.nearWorldPoint(OVERWORLD, WorldPoint.ORIGIN, 100.0, 5);

        assertTrue(result.isAvailable());
        assertEquals(2, result.orElseThrow().size());
    }
}
