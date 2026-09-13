package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Issue #35: an array's commanded mode survives a restart, and a payload that cannot be
 * interpreted honestly is refused rather than defaulted.
 */
class SensorExtensionCodecTest {

    private static final SensorExtensionCodec CODEC =
            new SensorExtensionCodec(SensorTypes.SURVEY_ARRAY);

    @ParameterizedTest
    @EnumSource(SensorMode.class)
    @DisplayName("every mode round-trips")
    void everyModeRoundTrips(SensorMode mode) {
        SensorExtension original = new SensorExtension(SensorTypes.SURVEY_ARRAY, mode);
        ComponentExtension decoded =
                CODEC.decode(CODEC.encode(original), SensorExtension.SCHEMA_VERSION);
        assertEquals(original, decoded);
    }

    @Test
    @DisplayName("a payload of the wrong length is refused")
    void aWrongLengthPayloadIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[] {0, 0}, SensorExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[0], SensorExtension.SCHEMA_VERSION));
    }

    @Test
    @DisplayName("an unknown schema version is refused rather than guessed at")
    void anUnknownSchemaIsRefused() {
        byte[] payload = CODEC.encode(
                new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE));
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(payload, 2));
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(payload, 0));
    }

    @Test
    @DisplayName("a mode ordinal outside the enum is refused rather than clamped")
    void anUnknownModeOrdinalIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[] {99}, SensorExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new byte[] {-1}, SensorExtension.SCHEMA_VERSION));
    }

    @Test
    @DisplayName("a codec refuses to encode another type's payload")
    void aMismatchedTypeIsRefused() {
        SensorExtension other = new SensorExtension(SensorTypes.SEARCH_ARRAY, SensorMode.ACTIVE);
        assertThrows(IllegalArgumentException.class, () -> CODEC.encode(other));
    }
}
