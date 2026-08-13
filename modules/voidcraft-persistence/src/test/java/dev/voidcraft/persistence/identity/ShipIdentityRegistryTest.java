package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipIdentityRegistryTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    @DisplayName("resolving a never-seen engine id mints a fresh key starting from the snapshot's counter")
    void mintsFreshKeyFromCounter() {
        ShipIdentityRegistry registry = new ShipIdentityRegistry(ShipIdentitySnapshot.EMPTY);
        assertEquals(new ShipKey(1), registry.resolve(100L));
        assertEquals(2L, registry.nextKeyValue());
    }

    @Test
    @DisplayName("this is the core Issue #8 guarantee: an engine id known from a restart resolves to its"
            + " persisted key, not a freshly minted one")
    void resolvesPersistedEngineIdToItsStoredKey() {
        ShipIdentitySnapshot snapshot = new ShipIdentitySnapshot(
                List.of(new ShipIdentityRecord(new ShipKey(9), 500L, OVERWORLD)), 10L, 0L);
        ShipIdentityRegistry registry = new ShipIdentityRegistry(snapshot);

        ShipKey resolved = registry.resolve(500L);

        assertEquals(new ShipKey(9), resolved);
        // Resolving a persisted engine id must not consume a new counter value.
        assertEquals(10L, registry.nextKeyValue());
    }

    @Test
    @DisplayName("resolving the same engine id twice returns the same key both times")
    void resolveIsMemoized() {
        ShipIdentityRegistry registry = new ShipIdentityRegistry(ShipIdentitySnapshot.EMPTY);
        ShipKey first = registry.resolve(7L);
        ShipKey second = registry.resolve(7L);
        assertEquals(first, second);
        assertEquals(2L, registry.nextKeyValue());
    }

    @Test
    @DisplayName("two different engine ids never receive the same key")
    void differentEngineIdsGetDifferentKeys() {
        ShipIdentityRegistry registry = new ShipIdentityRegistry(ShipIdentitySnapshot.EMPTY);
        ShipKey a = registry.resolve(1L);
        ShipKey b = registry.resolve(2L);
        assertNotEquals(a, b);
    }

    @Test
    @DisplayName("a newly minted key never collides with one already present in the loaded snapshot")
    void newlyMintedKeyNeverCollidesWithPersisted() {
        ShipIdentitySnapshot snapshot = new ShipIdentitySnapshot(
                List.of(new ShipIdentityRecord(new ShipKey(3), 500L, OVERWORLD)), 4L, 0L);
        ShipIdentityRegistry registry = new ShipIdentityRegistry(snapshot);

        ShipKey minted = registry.resolve(999L);

        assertEquals(new ShipKey(4), minted);
        assertNotEquals(new ShipKey(3), minted);
    }
}
