package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipIdentitySnapshotTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    @DisplayName("the empty snapshot has no ships and mints from one")
    void emptyIsFresh() {
        assertTrue(ShipIdentitySnapshot.EMPTY.ships().isEmpty());
        assertEquals(1L, ShipIdentitySnapshot.EMPTY.nextKeyValue());
        assertEquals(0L, ShipIdentitySnapshot.EMPTY.admissionCursor());
    }

    @Test
    @DisplayName("a snapshot refuses a next-key counter that would let a future mint repeat a stored key")
    void refusesNonIncreasingCounter() {
        List<ShipIdentityRecord> ships = List.of(new ShipIdentityRecord(new ShipKey(5), 100L, OVERWORLD));
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(ships, 5L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(ships, 1L, 0L));
        // Exactly one past the highest stored key is the smallest legal counter.
        assertEquals(6L, new ShipIdentitySnapshot(ships, 6L, 0L).nextKeyValue());
    }

    @Test
    @DisplayName("a snapshot refuses a non-positive next-key counter even when it holds no ships")
    void refusesNonPositiveCounter() {
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(List.of(), 0L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(List.of(), -1L, 0L));
    }

    @Test
    @DisplayName("a snapshot refuses a negative admission cursor")
    void refusesNegativeCursor() {
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(List.of(), 1L, -1L));
    }

    @Test
    @DisplayName("two records cannot claim the same Voidcraft key")
    void refusesDuplicateKey() {
        List<ShipIdentityRecord> ships = List.of(
                new ShipIdentityRecord(new ShipKey(1), 10L, OVERWORLD),
                new ShipIdentityRecord(new ShipKey(1), 11L, OVERWORLD));
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(ships, 2L, 0L));
    }

    @Test
    @DisplayName("two records cannot claim the same engine id, which is FaultCode.IDENTITY_COLLISION's case")
    void refusesDuplicateEngineId() {
        List<ShipIdentityRecord> ships = List.of(
                new ShipIdentityRecord(new ShipKey(1), 10L, OVERWORLD),
                new ShipIdentityRecord(new ShipKey(2), 10L, OVERWORLD));
        assertThrows(IllegalArgumentException.class, () -> new ShipIdentitySnapshot(ships, 3L, 0L));
    }

    @Test
    @DisplayName("the ship list is defensively copied and immutable")
    void listIsImmutable() {
        List<ShipIdentityRecord> mutable = new java.util.ArrayList<>();
        mutable.add(new ShipIdentityRecord(new ShipKey(1), 10L, OVERWORLD));
        ShipIdentitySnapshot snapshot = new ShipIdentitySnapshot(mutable, 2L, 0L);
        mutable.add(new ShipIdentityRecord(new ShipKey(2), 11L, OVERWORLD));
        assertEquals(1, snapshot.ships().size());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.ships().add(new ShipIdentityRecord(new ShipKey(3), 12L, OVERWORLD)));
    }
}
