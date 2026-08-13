package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipIdentityRecordTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    @DisplayName("a record carries the stable key, the engine id it was minted from, and its dimension")
    void carriesFields() {
        ShipIdentityRecord record = new ShipIdentityRecord(new ShipKey(4), 17L, OVERWORLD);
        assertEquals(new ShipKey(4), record.key());
        assertEquals(17L, record.engineId());
        assertEquals(OVERWORLD, record.dimension());
    }

    @Test
    @DisplayName("a record cannot be built without a key, since that is the identity it persists")
    void requiresKey() {
        assertThrows(NullPointerException.class, () -> new ShipIdentityRecord(null, 1L, OVERWORLD));
    }

    @Test
    @DisplayName("a record cannot be built without a dimension, since ADR-0002 treats it as part of identity")
    void requiresDimension() {
        assertThrows(NullPointerException.class, () -> new ShipIdentityRecord(new ShipKey(1), 1L, null));
    }
}
