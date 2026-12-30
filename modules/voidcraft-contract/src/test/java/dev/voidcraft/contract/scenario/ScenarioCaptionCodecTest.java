package dev.voidcraft.contract.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * The chase's words on the picture (chasestage, 2026-12-30): one caption, replaced by the next, gone after its time.
 */
class ScenarioCaptionCodecTest {

    private final ScenarioCaptionCodec codec = new ScenarioCaptionCodec();

    @Test
    void aCaptionCrossesTheWireAsItWasSent() {
        ScenarioCaption caption = new ScenarioCaption("VESSEL CLOSING IN", "Contact in 17 s", true, 160);
        byte[] bytes = codec.encode(caption);
        assertEquals(caption, codec.decode(bytes));
        assertTrue(bytes.length <= ScenarioCaptionCodec.MAX_BYTES);
        ScenarioCaption plain = new ScenarioCaption("You slip inside", "", false, 160);
        assertEquals(plain, codec.decode(codec.encode(plain)));
    }

    @Test
    void theLongestCaptionStillFitsItsBudget() {
        String title = "\u00e9".repeat(ScenarioCaption.TITLE_LIMIT);
        String line = "\u20ac".repeat(ScenarioCaption.LINE_LIMIT);
        byte[] bytes = codec.encode(new ScenarioCaption(title, line, false, ScenarioCaption.MAX_HOLD_TICKS));
        assertTrue(bytes.length <= ScenarioCaptionCodec.MAX_BYTES, bytes.length + " bytes");
    }

    @Test
    void aCaptionHeldNoTimeClearsThePicture() {
        assertTrue(ScenarioCaption.CLEAR.clears());
        assertFalse(new ScenarioCaption("Setting up", "Building the ships", false, 20).clears());
        assertEquals(ScenarioCaption.CLEAR, codec.decode(codec.encode(ScenarioCaption.CLEAR)));
    }

    @Test
    void aCaptionTooLongOrHeldTooLongIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCaption(
                "x".repeat(ScenarioCaption.TITLE_LIMIT + 1), "", false, 20));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCaption(
                "t", "x".repeat(ScenarioCaption.LINE_LIMIT + 1), false, 20));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCaption("t", "", false, -1));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCaption("t", "", false,
                ScenarioCaption.MAX_HOLD_TICKS + 1));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCaption("", "a line with no title", false, 20));
    }

    @Test
    void anotherVersionTrailingBytesOrATruncatedCaptionIsRefused() {
        byte[] bytes = codec.encode(new ScenarioCaption("You go after her", "", false, 160));
        byte[] newer = bytes.clone();
        newer[0] = (byte) (ScenarioCaptionCodec.VERSION + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(newer));
        byte[] trailing = Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(trailing));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(bytes, bytes.length - 2)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[ScenarioCaptionCodec.MAX_BYTES + 1]));
    }
}
