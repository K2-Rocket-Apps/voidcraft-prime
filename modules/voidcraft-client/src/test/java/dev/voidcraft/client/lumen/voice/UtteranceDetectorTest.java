package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UtteranceDetectorTest {

    private static final int RATE = 16_000;
    private static final int FRAME = UtteranceDetector.FRAME_SAMPLES;

    @Test
    @DisplayName("silence makes no utterance")
    void silence() {
        assertTrue(feed(new UtteranceDetector(), silent(2_000)).isEmpty());
    }

    @Test
    @DisplayName("a second of speech ends 700 ms after it, with 300 ms kept before and after")
    void oneUtterance() {
        UtteranceDetector detector = new UtteranceDetector();
        List<UtteranceDetector.Event> events = feed(detector, join(silent(300), speech(1_000), silent(1_000)));
        assertEquals(1, events.size());
        UtteranceDetector.Event.Ended ended = assertInstanceOf(UtteranceDetector.Event.Ended.class, events.get(0));
        // 15 frames of pre-roll, 50 of speech, 15 of tail.
        assertEquals(80 * FRAME, ended.audio().length());
        assertEquals(RATE, ended.audio().sampleRate());
        assertFalse(ended.cut());
        assertFalse(ended.headSent(), "1.6 s never reached the 1.8 s head");
        assertEquals(0, ended.audio().sample(0), "the pre-roll is the quiet before the word");
        assertFalse(detector.inUtterance());
    }

    @Test
    @DisplayName("the pause after the wake word does not end the utterance, and the head is sent while it goes on")
    void commaPauseAndHead() {
        List<UtteranceDetector.Event> events = feed(new UtteranceDetector(),
                join(silent(300), speech(500), silent(400), speech(1_000), silent(1_000)));
        assertEquals(2, events.size(), "one head and one end: " + events);
        UtteranceDetector.Event.Head head = assertInstanceOf(UtteranceDetector.Event.Head.class, events.get(0));
        assertEquals(90 * FRAME, head.audio().length(), "the head is the first 1.8 s");
        UtteranceDetector.Event.Ended ended = assertInstanceOf(UtteranceDetector.Event.Ended.class, events.get(1));
        assertTrue(ended.headSent());
        assertEquals(head.audio().sample(1_000), ended.audio().sample(1_000), "the head is the utterance's start");
    }

    @Test
    @DisplayName("a click shorter than 200 ms of sound makes no utterance")
    void click() {
        assertTrue(feed(new UtteranceDetector(), join(silent(300), speech(100), silent(1_500))).isEmpty());
    }

    @Test
    @DisplayName("an utterance that never falls quiet is cut at its limit")
    void cut() {
        UtteranceDetector.Config config = new UtteranceDetector.Config(0.008, 3.0, 3, 35, 15, 15, 10, 50, 100);
        List<UtteranceDetector.Event> events = feed(new UtteranceDetector(config), join(silent(300), speech(2_500)));
        UtteranceDetector.Event.Ended ended = (UtteranceDetector.Event.Ended) events.stream()
                .filter(UtteranceDetector.Event.Ended.class::isInstance).findFirst().orElseThrow();
        assertTrue(ended.cut());
        assertEquals(100 * FRAME, ended.audio().length());
    }

    @Test
    @DisplayName("a steady hum is learned as the noise floor, and speech over it is still heard")
    void humIsLearned() {
        UtteranceDetector detector = new UtteranceDetector();
        short[] hum = VoiceFakes.tone(RATE, 120, 0.028, RATE * 20);
        List<UtteranceDetector.Event> first = feed(detector, java.util.Arrays.copyOf(hum, RATE * 10));
        assertTrue(first.size() <= 2, "the hum is heard as sound at most once, while the floor learns it: " + first);
        List<UtteranceDetector.Event> later = feed(detector, java.util.Arrays.copyOfRange(hum, RATE * 10, RATE * 20));
        assertTrue(later.isEmpty(), "once learned, the hum makes no utterance: " + later);
        assertTrue(detector.noiseFloor() > 0.015, "floor " + detector.noiseFloor());
        List<UtteranceDetector.Event> spoken = feed(detector, join(speech(1_000), silent(1_000)));
        assertEquals(1, spoken.size(), "speech over the learned hum is heard");
    }

    @Test
    @DisplayName("reset forgets the utterance under way")
    void reset() {
        UtteranceDetector detector = new UtteranceDetector();
        feed(detector, join(silent(300), speech(600)));
        assertTrue(detector.inUtterance());
        detector.reset();
        assertFalse(detector.inUtterance());
        assertTrue(feed(detector, silent(1_000)).isEmpty(), "nothing of the forgotten utterance is reported");
    }

    @Test
    @DisplayName("audio arrives in any chunk size")
    void chunking() {
        short[] audio = join(silent(300), speech(1_000), silent(1_000));
        UtteranceDetector whole = new UtteranceDetector();
        List<UtteranceDetector.Event> once = whole.accept(audio);
        UtteranceDetector odd = new UtteranceDetector();
        List<UtteranceDetector.Event> pieces = new ArrayList<>();
        for (int at = 0; at < audio.length; at += 77) {
            pieces.addAll(odd.accept(java.util.Arrays.copyOfRange(audio, at, Math.min(audio.length, at + 77))));
        }
        assertEquals(once, pieces);
    }

    private static List<UtteranceDetector.Event> feed(UtteranceDetector detector, short[] audio) {
        List<UtteranceDetector.Event> events = new ArrayList<>();
        for (int at = 0; at < audio.length; at += 800) {
            events.addAll(detector.accept(java.util.Arrays.copyOfRange(audio, at, Math.min(audio.length, at + 800))));
        }
        return events;
    }

    static short[] speech(int millis) {
        return VoiceFakes.tone(RATE, 220, 0.3, RATE * millis / 1000);
    }

    static short[] silent(int millis) {
        return new short[RATE * millis / 1000];
    }

    static short[] join(short[]... parts) {
        int length = 0;
        for (short[] part : parts) {
            length += part.length;
        }
        short[] out = new short[length];
        int at = 0;
        for (short[] part : parts) {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }
}
