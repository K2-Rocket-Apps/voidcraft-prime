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
    /** The gate as it was before Issue #526, with no early head, for the tests of what it does besides. */
    private static final UtteranceDetector.Config BEFORE_526 = new UtteranceDetector.Config(0.008, 3.0, 3, 35, 15, 15,
            10, 90, 500);

    @Test
    @DisplayName("silence makes no utterance")
    void silence() {
        assertTrue(feed(new UtteranceDetector(), silent(2_000)).isEmpty());
    }

    @Test
    @DisplayName("a second of speech ends 700 ms after it, with 300 ms kept before and after")
    void oneUtterance() {
        UtteranceDetector detector = new UtteranceDetector(BEFORE_526);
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
        List<UtteranceDetector.Event> events = feed(new UtteranceDetector(BEFORE_526),
                join(silent(300), speech(500), silent(400), speech(1_000), silent(1_000)));
        assertEquals(2, events.size(), "one head and one end: " + events);
        UtteranceDetector.Event.Head head = assertInstanceOf(UtteranceDetector.Event.Head.class, events.get(0));
        assertEquals(90 * FRAME, head.audio().length(), "the head is the first 1.8 s");
        UtteranceDetector.Event.Ended ended = assertInstanceOf(UtteranceDetector.Event.Ended.class, events.get(1));
        assertTrue(ended.headSent());
        assertEquals(head.audio().sample(1_000), ended.audio().sample(1_000), "the head is the utterance's start");
    }

    @Test
    @DisplayName("Issue #526: a short utterance is sent as an early head after 300 ms of quiet, 400 ms before its end")
    void earlyHead() {
        UtteranceDetector detector = new UtteranceDetector();
        List<UtteranceDetector.Event> events = new ArrayList<>();
        List<Integer> at = new ArrayList<>();
        short[] audio = join(silent(300), speech(500), silent(1_000));
        for (int offset = 0; offset < audio.length; offset += FRAME) {
            for (UtteranceDetector.Event event : detector.accept(java.util.Arrays.copyOfRange(audio, offset,
                    offset + FRAME))) {
                events.add(event);
                at.add((offset + FRAME) * 1000 / RATE);
            }
        }
        assertEquals(2, events.size(), events.toString());
        UtteranceDetector.Event.Head head = assertInstanceOf(UtteranceDetector.Event.Head.class, events.get(0));
        UtteranceDetector.Event.Ended ended = assertInstanceOf(UtteranceDetector.Event.Ended.class, events.get(1));
        assertTrue(head.early());
        assertEquals(1_100, at.get(0), "300 ms after the speech ended at 800 ms");
        assertEquals(1_500, at.get(1), "and the end 700 ms after it, as before");
        assertEquals(ended.audio(), head.audio(), "the same clip, 400 ms sooner");
    }

    @Test
    @DisplayName("an utterance that goes on after its early head sends nothing more until it ends")
    void earlyHeadThenMore() {
        List<UtteranceDetector.Event> events = feed(new UtteranceDetector(),
                join(silent(300), speech(500), silent(400), speech(1_000), silent(1_000)));
        assertEquals(2, events.size(), events.toString());
        UtteranceDetector.Event.Head head = assertInstanceOf(UtteranceDetector.Event.Head.class, events.get(0));
        assertTrue(head.early());
        assertEquals((15 + 25 + 15) * FRAME, head.audio().length(), "the pre-roll, the word and its tail");
        UtteranceDetector.Event.Ended ended = assertInstanceOf(UtteranceDetector.Event.Ended.class, events.get(1));
        assertTrue(ended.audio().length() > head.audio().length() + 50 * FRAME, "the end holds what came after");
    }

    @Test
    @DisplayName("a long utterance still sends its head at 1.8 s while it is loud, and no early head after it")
    void longUtteranceHead() {
        List<UtteranceDetector.Event> events = feed(new UtteranceDetector(),
                join(silent(300), speech(2_500), silent(1_000)));
        assertEquals(2, events.size(), events.toString());
        UtteranceDetector.Event.Head head = assertInstanceOf(UtteranceDetector.Event.Head.class, events.get(0));
        assertFalse(head.early());
        assertEquals(90 * FRAME, head.audio().length());
    }

    @Test
    @DisplayName("through the voice band the chime's loud notes start nothing, and a voice starts an utterance at once")
    void voiceBand() {
        UtteranceDetector detector = new UtteranceDetector();
        feed(detector, silent(500));
        double floor = detector.noiseFloor();
        short[] chime = join(VoiceFakes.tone(RATE, Chime.FIRST_HZ, 0.4, RATE / 10),
                VoiceFakes.tone(RATE, Chime.SECOND_HZ, 0.4, RATE / 5));
        assertTrue(feed(detector, chime, UtteranceDetector.Gate.VOICE_BAND).isEmpty());
        assertFalse(detector.inUtterance(), "the chime, at -8 dBFS, is not a voice");
        assertEquals(floor, detector.noiseFloor(), "nor is it the room");
        assertTrue(feed(new UtteranceDetector(), join(silent(500), chime, silent(1_000))).stream()
                .anyMatch(UtteranceDetector.Event.Ended.class::isInstance), "heard as it is, it would have been one");
        List<UtteranceDetector.Event> voice = feed(detector, speech(100), UtteranceDetector.Gate.VOICE_BAND);
        assertTrue(voice.isEmpty() && detector.inUtterance(), "a voice in the band starts one");
        List<UtteranceDetector.Event> rest = feed(detector, join(speech(900), silent(1_000)));
        UtteranceDetector.Event.Ended ended = (UtteranceDetector.Event.Ended) rest.stream()
                .filter(UtteranceDetector.Event.Ended.class::isInstance).findFirst().orElseThrow();
        assertFalse(ended.overCue(), "and it was heard from its start");
        assertEquals(1_000 + 700, ended.sinceStartMillis(), 60, "its start is when the voice began");
    }

    @Test
    @DisplayName("through a closed gate nothing starts; a sound going on when it opens is marked as begun over it")
    void closedGate() {
        UtteranceDetector detector = new UtteranceDetector();
        feed(detector, silent(500));
        assertTrue(feed(detector, speech(600), UtteranceDetector.Gate.CLOSED).isEmpty());
        assertFalse(detector.inUtterance(), "nothing starts while it is closed");
        List<UtteranceDetector.Event> after = feed(detector, join(speech(800), silent(1_000)));
        UtteranceDetector.Event.Ended ended = (UtteranceDetector.Event.Ended) after.stream()
                .filter(UtteranceDetector.Event.Ended.class::isInstance).findFirst().orElseThrow();
        assertTrue(ended.overCue(), "its start was under the gate");
        assertTrue(after.stream().filter(UtteranceDetector.Event.Head.class::isInstance)
                .allMatch(event -> ((UtteranceDetector.Event.Head) event).overCue()), "its head says so too");

        UtteranceDetector paused = new UtteranceDetector();
        feed(paused, silent(500));
        feed(paused, join(speech(600), silent(200)), UtteranceDetector.Gate.CLOSED);
        List<UtteranceDetector.Event> rest = feed(paused, join(silent(200), speech(800), silent(1_000)));
        UtteranceDetector.Event.Ended remainder = (UtteranceDetector.Event.Ended) rest.stream()
                .filter(UtteranceDetector.Event.Ended.class::isInstance).findFirst().orElseThrow();
        assertTrue(remainder.overCue(),
                "a 400 ms pause in the sentence, across the opening, does not make the rest of it whole");

        UtteranceDetector echo = new UtteranceDetector();
        feed(echo, silent(500));
        feed(echo, join(speech(600), silent(300)), UtteranceDetector.Gate.CLOSED);
        List<UtteranceDetector.Event> later = feed(echo, join(silent(500), speech(800), silent(1_000)));
        UtteranceDetector.Event.Ended clean = (UtteranceDetector.Event.Ended) later.stream()
                .filter(UtteranceDetector.Event.Ended.class::isInstance).findFirst().orElseThrow();
        assertFalse(clean.overCue(), "a sound that died away 800 ms before, more than ends an utterance, leaves the"
                + " next one whole");
    }

    @Test
    @DisplayName("an utterance under way is heard to its end whatever the gate")
    void gateDoesNotCutAnUtterance() {
        UtteranceDetector detector = new UtteranceDetector();
        feed(detector, join(silent(300), speech(400)));
        assertTrue(detector.inUtterance());
        List<UtteranceDetector.Event> rest = feed(detector, join(speech(400), silent(1_000)),
                UtteranceDetector.Gate.CLOSED);
        UtteranceDetector.Event.Ended ended = (UtteranceDetector.Event.Ended) rest.stream()
                .filter(UtteranceDetector.Event.Ended.class::isInstance).findFirst().orElseThrow();
        assertFalse(ended.overCue());
        assertEquals((15 + 40 + 15) * FRAME, ended.audio().length(), "all of it");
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
        assertEquals(1, spoken.stream().filter(UtteranceDetector.Event.Ended.class::isInstance).count(),
                "speech over the learned hum is heard: " + spoken);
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
        return feed(detector, audio, UtteranceDetector.Gate.OPEN);
    }

    private static List<UtteranceDetector.Event> feed(UtteranceDetector detector, short[] audio,
            UtteranceDetector.Gate gate) {
        List<UtteranceDetector.Event> events = new ArrayList<>();
        for (int at = 0; at < audio.length; at += 800) {
            events.addAll(detector.accept(java.util.Arrays.copyOfRange(audio, at, Math.min(audio.length, at + 800)),
                    gate));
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
