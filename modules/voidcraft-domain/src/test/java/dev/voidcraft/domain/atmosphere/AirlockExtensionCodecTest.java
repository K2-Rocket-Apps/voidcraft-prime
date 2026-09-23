package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The persisted half of "airlock state survives unload/reload and a restart mid-cycle".
 *
 * <p>An unreadable payload is refused rather than defaulted, because a lock that silently parked
 * itself on a byte it did not understand would be a hull that reports sealed while a door is open.
 */
class AirlockExtensionCodecTest {

    private final AirlockExtensionCodec codec = new AirlockExtensionCodec();

    @Test
    @DisplayName("every phase and side round-trips with its clock")
    void everyStateRoundTrips() {
        for (AirlockPhase phase : AirlockPhase.values()) {
            for (AirlockSide side : AirlockSide.values()) {
                AirlockExtension original = new AirlockExtension(phase, side, 4_242);
                assertEquals(original, codec.decode(
                        codec.encode(original), AirlockExtension.SCHEMA_VERSION));
            }
        }
    }

    @Test
    @DisplayName("the clock survives its full unsigned-short range")
    void theClockSurvivesItsRange() {
        for (int ticks : new int[] {0, 1, 255, 256, 65_534, AirlockExtension.MAXIMUM_TICKS_IN_PHASE}) {
            AirlockExtension original =
                    new AirlockExtension(AirlockPhase.UNLOCKED, AirlockSide.EXTERIOR, ticks);
            assertEquals(
                    ticks,
                    ((AirlockExtension) codec.decode(
                                    codec.encode(original), AirlockExtension.SCHEMA_VERSION))
                            .ticksInPhase());
        }
    }

    @Test
    @DisplayName("the encoded payload is four bytes and names this type")
    void theShapeIsFixed() {
        assertEquals(4, codec.encode(AirlockExtension.PARKED).length);
        assertEquals(AtmosphereTypes.AIRLOCK_CONTROLLER, codec.typeId());
        assertEquals(AirlockExtension.SCHEMA_VERSION, codec.schemaVersion());
    }

    @Test
    @DisplayName("an unknown schema, length, phase or side is refused rather than guessed")
    void corruptPayloadsAreRefused() {
        byte[] good = codec.encode(AirlockExtension.PARKED);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(good, 2));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[3], 1));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(new byte[] {(byte) 0x7F, 0, 0, 0}, 1));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(new byte[] {0, (byte) 0x7F, 0, 0}, 1));
    }

    @Test
    @DisplayName("a payload of another type is refused")
    void anotherTypesPayloadIsRefused() {
        assertThrows(
                IllegalArgumentException.class, () -> codec.encode(LifeSupportExtension.ENABLED));
    }

    @Test
    @DisplayName("a freshly placed controller is parked, sealed, and clock-zero")
    void theDefaultIsParked() {
        assertEquals(AirlockPhase.IDLE, AirlockExtension.PARKED.phase());
        assertEquals(0, AirlockExtension.PARKED.ticksInPhase());
        assertThrows(IllegalArgumentException.class,
                () -> new AirlockExtension(AirlockPhase.IDLE, AirlockSide.INTERIOR, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new AirlockExtension(
                        AirlockPhase.IDLE,
                        AirlockSide.INTERIOR,
                        AirlockExtension.MAXIMUM_TICKS_IN_PHASE + 1));
    }

    @Test
    @DisplayName("the clock saturates rather than overflowing its field")
    void theClockSaturates() {
        AirlockExtension full = new AirlockExtension(
                AirlockPhase.UNLOCKED, AirlockSide.INTERIOR,
                AirlockExtension.MAXIMUM_TICKS_IN_PHASE);

        assertEquals(full, full.ticked());
    }
}
