package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The power link extension's payload rules and codec refusals. */
class PowerLinkExtensionCodecTest {

    @Test
    @DisplayName("every power type round-trips its payload")
    void roundTrip() {
        for (ComponentTypeId type : new ComponentTypeId[] {
                PowerTypes.CONDUIT, PowerTypes.BREAKER, PowerTypes.GENERATOR,
                PowerTypes.STORAGE, PowerTypes.CONSUMER}) {
            PowerLinkExtensionCodec codec = new PowerLinkExtensionCodec(type);
            PowerLinkExtension original = new PowerLinkExtension(
                    type, 7, 21, !type.equals(PowerTypes.BREAKER));
            ComponentExtension decoded = codec.decode(
                    codec.encode(original), PowerLinkExtension.SCHEMA_VERSION);
            assertEquals(original, decoded);
        }
    }

    @Test
    @DisplayName("an open switch round-trips only on a breaker")
    void openBreakerRoundTrips() {
        PowerLinkExtensionCodec codec = new PowerLinkExtensionCodec(PowerTypes.BREAKER);
        PowerLinkExtension open = new PowerLinkExtension(PowerTypes.BREAKER, 0, 16, false);
        assertEquals(open, codec.decode(codec.encode(open), PowerLinkExtension.SCHEMA_VERSION));
    }

    @Test
    @DisplayName("only a breaker may be open")
    void nonBreakerCannotBeOpen() {
        assertThrows(IllegalArgumentException.class,
                () -> new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, false));
    }

    @Test
    @DisplayName("negative capacities and foreign types are refused")
    void invalidPayloadsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new PowerLinkExtension(PowerTypes.CONDUIT, -1, 16, true));
        assertThrows(IllegalArgumentException.class,
                () -> new PowerLinkExtension(PowerTypes.CONDUIT, 0, -1, true));
        assertThrows(IllegalArgumentException.class,
                () -> new PowerLinkExtension(FOREIGN, 0, 16, true));
    }

    @Test
    @DisplayName("an unknown schema version or truncated payload is refused, not guessed")
    void codecRefusals() {
        PowerLinkExtensionCodec codec = new PowerLinkExtensionCodec(PowerTypes.CONDUIT);
        byte[] encoded = codec.encode(new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, true));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(encoded, 2));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(new byte[] {1, 2, 3}, PowerLinkExtension.SCHEMA_VERSION));
        assertThrows(IllegalArgumentException.class,
                () -> new PowerLinkExtensionCodec(FOREIGN));
    }

    @Test
    @DisplayName("the diagnostic summary is a bounded phrase, not a payload dump")
    void diagnosticSummaryIsBounded() {
        PowerLinkExtension extension = new PowerLinkExtension(PowerTypes.BREAKER, 0, 16, false);
        assertTrue(extension.diagnosticSummary().contains("closed=false"));
        assertTrue(extension.diagnosticSummary().length() < 120);
    }

    /** A non-power type id for refusal tests. */
    private static final ComponentTypeId FOREIGN =
            new ComponentTypeId("voidcraft", "thruster/main");
}
