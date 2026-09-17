package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Issue #36: an emitter's commanded mode survives a restart, and a payload that cannot be
 * interpreted honestly is refused rather than defaulted.
 */
class EwarExtensionCodecTest {

    private static final EwarExtensionCodec CODEC = new EwarExtensionCodec(EwarTypes.JAMMER_ARRAY);

    @ParameterizedTest
    @EnumSource(EwarMode.class)
    @DisplayName("every mode round-trips")
    void everyModeRoundTrips(EwarMode mode) {
        EwarExtension original = new EwarExtension(EwarTypes.JAMMER_ARRAY, mode);
        ComponentExtension decoded =
                CODEC.decode(CODEC.encode(original), EwarExtension.SCHEMA_VERSION);
        assertEquals(original, decoded);
    }

    @Test
    @DisplayName("a codec refuses to encode another subsystem's payload entirely")
    void aForeignExtensionIsRefused() {
        SensorExtension foreign =
                new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE);
        assertThrows(IllegalArgumentException.class, () -> CODEC.encode(foreign));
    }

    @Test
    @DisplayName("a codec refuses to encode the right class carrying another type's id")
    void aMismatchedTypeIdIsRefused() {
        EwarExtension other = new EwarExtension(EwarTypes.DECOY_LAUNCHER, EwarMode.BARRAGE);
        assertThrows(IllegalArgumentException.class, () -> CODEC.encode(other));
    }

    @Test
    @DisplayName("an unknown schema version is refused rather than guessed at")
    void anUnknownSchemaIsRefused() {
        byte[] payload = CODEC.encode(new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.BARRAGE));
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(payload, 2));
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(payload, 0));
    }

    @Test
    @DisplayName("a payload of the wrong length is refused")
    void aWrongLengthPayloadIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[] {0, 0}, EwarExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[0], EwarExtension.SCHEMA_VERSION));
    }

    @Test
    @DisplayName("a mode ordinal outside the enum is refused rather than clamped")
    void anUnknownModeOrdinalIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[] {99}, EwarExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[] {-1}, EwarExtension.SCHEMA_VERSION));
    }
}
