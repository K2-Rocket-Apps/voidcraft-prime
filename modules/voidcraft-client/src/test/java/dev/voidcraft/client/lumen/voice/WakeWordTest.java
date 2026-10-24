package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WakeWordTest {

    @Test
    @DisplayName("what Moonshine wrote for the synthesized wake words is confirmed, with the order after it")
    void moonshineTranscriptsOfTheWakeWord() {
        // Every line here is what Moonshine base wrote for a Kokoro clip on 2026-10-24 (ADR-0138).
        assertEquals(Optional.of("rays shields"), WakeWord.order("Lumen rays shields"));
        assertEquals(Optional.of("raised shields."), WakeWord.order("Lumen raised shields."));
        assertEquals(Optional.of("set course for the station."),
                WakeWord.order("Ok, lumen, set course for the station."));
        assertEquals(Optional.of("set course for the station."),
                WakeWord.order("OK, Lumen set course for the station."));
        assertEquals(Optional.of("that course for the station."),
                WakeWord.order("Okay, lumens that course for the station."));
        assertEquals(Optional.of(""), WakeWord.order("Lumen."));
        assertEquals(Optional.of(""), WakeWord.order("Lumens."));
        assertEquals(Optional.of(""), WakeWord.order("Lemons"));
    }

    @Test
    @DisplayName("what the spotter falsely woke for, and what noise made of the name, are refused")
    void falseWakesAreRefused() {
        assertEquals(Optional.empty(), WakeWord.order("The luminous nebula is beautiful."));
        assertEquals(Optional.empty(), WakeWord.order("3. The luminous nebula is"));
        assertEquals(Optional.empty(), WakeWord.order("Okay, woman, set course for the station."));
        assertEquals(Optional.empty(), WakeWord.order("Illuminate the forward deck."));
        assertEquals(Optional.empty(), WakeWord.order("Human error caused the breach."));
        assertEquals(Optional.empty(), WakeWord.order("Raise shields and hold position."));
        assertEquals(Optional.empty(), WakeWord.order(""));
        assertEquals(Optional.empty(), WakeWord.order(null));
    }

    @Test
    @DisplayName("the wake word must come first, after at most two fillers")
    void positionMatters() {
        assertEquals(Optional.empty(), WakeWord.order("Lights, Lumen."), "not first");
        assertEquals(Optional.of("status"), WakeWord.order("Hey, okay, Lumen, status"));
        assertEquals(Optional.empty(), WakeWord.order("Um, hey, okay, Lumen, status"), "three fillers");
        assertEquals(Optional.of("Raise shields!"), WakeWord.order("  LUMEN —  Raise shields!"));
        assertEquals(Optional.of(""), WakeWord.order("Lumen... ?"), "punctuation alone is no order");
    }

    @Test
    @DisplayName("a word is the wake word within one edit, plural or possessive, or as the recognizer writes it")
    void spellings() {
        for (String word : new String[] {"lumen", "lumin", "lumon", "luman", "lumens", "lumens", "lemon", "looman"}) {
            assertTrue(WakeWord.isWakeWord(word), word);
        }
        assertTrue(WakeWord.isWakeWord(WakeWord.normalize("Lumen's")));
        for (String word : new String[] {"woman", "human", "luminous", "lumber", "linen", "lemonade", "men", "lume"}) {
            assertEquals("lume".equals(word), WakeWord.isWakeWord(word), word);
        }
        assertEquals(0, WakeWord.editDistance("lumen", "lumen"));
        assertEquals(3, WakeWord.editDistance("woman", "lumen"));
        assertEquals(4, WakeWord.editDistance("luminous", "lumen"));
    }

    @Test
    @DisplayName("in the follow-up window the order needs no wake word, and a repeated one is dropped")
    void followUp() {
        assertEquals("Raise shields.", WakeWord.followUp("Raise shields."), "the order keeps its own case");
        assertEquals("raise shields.", WakeWord.followUp("Lumen, raise shields."));
        assertEquals("", WakeWord.followUp("..."));
        assertEquals("", WakeWord.followUp(null));
    }

    @Test
    @DisplayName("the keyword line is the model's BPE pieces for LUMEN, with the measured boost and threshold")
    void keywordLine() {
        assertEquals("▁ LU M EN :1.5 #0.25 @LUMEN", WakeWord.KEYWORD_LINE);
        assertTrue(WakeWord.KEYWORD_LINE.endsWith("@" + WakeWord.KEYWORD_LABEL));
        assertFalse(WakeWord.KEYWORD_LINE.contains("\n"));
    }
}
