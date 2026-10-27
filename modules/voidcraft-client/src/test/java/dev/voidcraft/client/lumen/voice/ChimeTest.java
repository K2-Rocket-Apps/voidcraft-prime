package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #526: the activation chime is a short, clean rising pair of notes, made here without any sound file. */
class ChimeTest {

    private final Pcm chime = Chime.clip();
    private final short[] samples = chime.samples();

    @Test
    @DisplayName("it is about a fifth of a second at Kokoro's rate, the same clip every time")
    void shape() {
        assertEquals(SherpaKokoroSynthesizer.SAMPLE_RATE, chime.sampleRate());
        assertEquals(210, chime.durationMillis());
        assertSame(chime, Chime.clip());
    }

    @Test
    @DisplayName("it fades in from silence and out to silence, so neither end clicks, and peaks at -6 dBFS")
    void clean() {
        assertEquals(0, samples[0]);
        assertEquals(0, samples[samples.length - 1]);
        assertEquals(Math.round(Chime.PEAK * Short.MAX_VALUE), chime.peak(), 1);
        int millisecond = chime.sampleRate() / 1000;
        for (int i = 0; i < millisecond; i++) {
            assertTrue(Math.abs(samples[i]) < 0.1 * Short.MAX_VALUE, "rising at " + i + ": " + samples[i]);
            assertTrue(Math.abs(samples[samples.length - 1 - i]) < 0.1 * Short.MAX_VALUE, "falling at " + i);
        }
    }

    @Test
    @DisplayName("it rises: E6 is the loudest pitch at its start, B6 near its end")
    void rises() {
        int rate = chime.sampleRate();
        short[] head = java.util.Arrays.copyOfRange(samples, rate * 10 / 1000, rate * 60 / 1000);
        short[] tail = java.util.Arrays.copyOfRange(samples, rate * 100 / 1000, rate * 170 / 1000);
        assertTrue(VoiceFakes.amplitudeAt(head, rate, Chime.FIRST_HZ) > 4 * VoiceFakes.amplitudeAt(head, rate,
                Chime.SECOND_HZ), "the first note first");
        assertTrue(VoiceFakes.amplitudeAt(tail, rate, Chime.SECOND_HZ) > 4 * VoiceFakes.amplitudeAt(tail, rate,
                Chime.FIRST_HZ), "the second note last");
    }
}
