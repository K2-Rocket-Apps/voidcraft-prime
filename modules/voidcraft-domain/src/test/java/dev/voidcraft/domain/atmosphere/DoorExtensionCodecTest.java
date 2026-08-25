package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.atmosphere.DoorControlMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DoorExtensionCodecTest {

    private final DoorExtensionCodec codec = new DoorExtensionCodec();

    @Test
    @DisplayName("schema 2 round-trips automatic open and closed positions")
    void roundTrip() {
        for (boolean open : new boolean[] {false, true}) {
            DoorExtension original = new DoorExtension(open, DoorControlMode.AUTOMATIC);
            assertEquals(
                    original,
                    codec.decode(codec.encode(original), DoorExtension.SCHEMA_VERSION));
        }
    }

    @Test
    @DisplayName("schema 1 reload migrates to an equivalent safe manual override")
    void migrateSchemaOne() {
        assertEquals(
                new DoorExtension(false, DoorControlMode.MANUAL_CLOSED),
                codec.decode(new byte[] {0}, 1));
        assertEquals(
                new DoorExtension(true, DoorControlMode.MANUAL_OPEN),
                codec.decode(new byte[] {1}, 1));
    }

    @Test
    @DisplayName("unknown state, mode, length, and future schema are refused")
    void corruptPayloadsRefused() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[] {2, 0}, 2));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[] {0, 99}, 2));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[] {0}, 2));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[] {0, 0}, 3));
    }
}
