package dev.voidcraft.domain.tractor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.tractor.TractorEmitterExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The tractor emitter's saved state (ADR-0081 D2): schema 2 adds the tow length after ADR-0072's three ints,
 * and a schema 1 payload saved before it still loads, with no tow length set.
 */
class TractorEmitterExtensionCodecTest {

    private final TractorEmitterExtensionCodec codec = new TractorEmitterExtensionCodec(TractorTypes.EMITTER);

    @Test
    @DisplayName("schema 2 is strength, heat, tripped and tow length as four big-endian ints")
    void schemaTwoGolden() {
        TractorEmitterExtension emitter = new TractorEmitterExtension(TractorTypes.EMITTER, 700, 450, true, 385);
        byte[] expected = {
            0, 0, 0x02, (byte) 0xBC,
            0, 0, 0x01, (byte) 0xC2,
            0, 0, 0, 1,
            0, 0, 0x01, (byte) 0x81
        };
        assertEquals(2, codec.schemaVersion());
        assertArrayEquals(expected, codec.encode(emitter));
        assertEquals(emitter, codec.decode(expected, 2));
    }

    @Test
    @DisplayName("a schema 1 payload, saved before tow lengths, loads with none set and is saved again at 2")
    void schemaOneStillLoads() {
        byte[] saved = {0, 0, 0x03, (byte) 0xE8, 0, 0, 0, 0x28, 0, 0, 0, 0};
        TractorEmitterExtension loaded = (TractorEmitterExtension) codec.decode(saved, 1);
        assertEquals(1000, loaded.strengthPermille());
        assertEquals(40, loaded.heat());
        assertFalse(loaded.tripped());
        assertEquals(0, loaded.towLengthDecimetres());
        assertFalse(loaded.hasTowLength());
        assertEquals(16, codec.encode(loaded).length, "re-saved at schema 2");
    }

    @Test
    @DisplayName("a payload of the wrong length for its schema, or an unknown schema, is refused")
    void malformedPayloadsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[16], 1));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[12], 2));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[16], 3));
        byte[] longTether = {0, 0, 0x03, (byte) 0xE8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x0F, (byte) 0xA0};
        assertThrows(IllegalArgumentException.class, () -> codec.decode(longTether, 2),
                "4,000 dm is past the 3,000 dm a tow length may be");
    }
}
