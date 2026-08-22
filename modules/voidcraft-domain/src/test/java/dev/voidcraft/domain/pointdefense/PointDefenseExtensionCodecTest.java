package dev.voidcraft.domain.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.Test;

class PointDefenseExtensionCodecTest {

    @Test
    void roundTripsThroughEncodeDecode() {
        PointDefenseExtensionCodec codec = new PointDefenseExtensionCodec();
        PointDefenseExtension original = new PointDefenseExtension(
                PointDefenseTypes.MOUNT,
                new PointDefenseState(42, 7, ThermalAlarmLevel.WARNING, PointDefenseMode.MANUAL));

        byte[] encoded = codec.encode(original);
        PointDefenseExtension decoded = (PointDefenseExtension) codec.decode(encoded, codec.schemaVersion());

        assertEquals(original, decoded);
    }

    @Test
    void refusesUnknownSchemaVersion() {
        PointDefenseExtensionCodec codec = new PointDefenseExtensionCodec();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0], 99));
    }

    @Test
    void refusesWrongPayloadLength() {
        PointDefenseExtensionCodec codec = new PointDefenseExtensionCodec();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[3], codec.schemaVersion()));
    }
}
