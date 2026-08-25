package dev.voidcraft.domain.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import org.junit.jupiter.api.Test;

class LauncherExtensionCodecTest {

    @Test
    void roundTripsThroughEncodeDecode() {
        LauncherExtensionCodec codec = new LauncherExtensionCodec();
        LauncherExtension original = new LauncherExtension(
                LauncherTypes.LAUNCHER_MOUNT, MunitionKind.MISSILE,
                new LauncherState(42, 7, ThermalAlarmLevel.WARNING));
        byte[] encoded = codec.encode(original);
        LauncherExtension decoded = (LauncherExtension) codec.decode(encoded, codec.schemaVersion());
        assertEquals(original, decoded);
    }

    @Test
    void refusesUnknownSchemaVersion() {
        LauncherExtensionCodec codec = new LauncherExtensionCodec();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0], 99));
    }

    @Test
    void refusesWrongPayloadLength() {
        LauncherExtensionCodec codec = new LauncherExtensionCodec();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[3], codec.schemaVersion()));
    }
}
