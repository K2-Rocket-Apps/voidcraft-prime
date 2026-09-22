package dev.voidcraft.domain.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MagazineExtensionCodecTest {

    @Test
    void roundTripsThroughEncodeDecode() {
        MagazineExtensionCodec codec = new MagazineExtensionCodec();
        MagazineExtension original = new MagazineExtension(
                LauncherTypes.MAGAZINE, Optional.of(new ComponentKey(17L)), MunitionKind.TORPEDO,
                new MagazineState(6, 3, MunitionKind.TORPEDO));
        byte[] encoded = codec.encode(original);
        MagazineExtension decoded = (MagazineExtension) codec.decode(encoded, codec.schemaVersion());
        assertEquals(original, decoded);
    }

    @Test
    void roundTripsAnUnassociatedMagazine() {
        MagazineExtensionCodec codec = new MagazineExtensionCodec();
        MagazineExtension original = new MagazineExtension(
                LauncherTypes.MAGAZINE, Optional.empty(), MunitionKind.MISSILE,
                new MagazineState(2, 0, MunitionKind.MISSILE));
        byte[] encoded = codec.encode(original);
        MagazineExtension decoded = (MagazineExtension) codec.decode(encoded, codec.schemaVersion());
        assertEquals(original, decoded);
        assertEquals(Optional.empty(), decoded.feedsLauncher());
    }

    @Test
    void refusesUnknownSchemaVersion() {
        MagazineExtensionCodec codec = new MagazineExtensionCodec();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0], 99));
    }

    @Test
    void refusesWrongPayloadLength() {
        MagazineExtensionCodec codec = new MagazineExtensionCodec();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[3], codec.schemaVersion()));
    }
}
