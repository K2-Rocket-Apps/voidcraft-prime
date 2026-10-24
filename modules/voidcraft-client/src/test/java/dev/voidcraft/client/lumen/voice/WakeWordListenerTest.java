package dev.voidcraft.client.lumen.voice;

import static dev.voidcraft.client.lumen.voice.UtteranceDetectorTest.join;
import static dev.voidcraft.client.lumen.voice.UtteranceDetectorTest.silent;
import static dev.voidcraft.client.lumen.voice.UtteranceDetectorTest.speech;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WakeWordListenerTest {

    private final AtomicLong clock = new AtomicLong(1_000_000);
    private final AtomicBoolean speaking = new AtomicBoolean();
    private final FakeMicrophone microphone = new FakeMicrophone();
    private final Calls<Boolean> spotter = new Calls<>();
    private final Calls<String> recognizer = new Calls<>();
    private final Heard heard = new Heard();
    private final WakeWordListener listener = new WakeWordListener(microphone, spotter::call, recognizer::call,
            speaking::get, clock::get, heard);

    @Test
    @DisplayName("nothing is opened until it is wanted, and the microphone closes the moment it is not")
    void wantedOrNot() {
        listener.update(false);
        assertEquals(0, microphone.starts);
        listener.update(true);
        assertEquals(1, microphone.starts);
        assertTrue(listener.listening());
        assertEquals(List.of("listening"), heard.log);
        listener.update(true);
        assertEquals(1, microphone.starts, "an open microphone is kept");
        listener.update(false);
        assertEquals(1, microphone.stops);
        assertFalse(listener.listening());
        assertEquals("off", listener.status());
    }

    @Test
    @DisplayName("\"Lumen, raise shields\": the head is spotted while the player talks, the whole is transcribed")
    void wakeAndOrder() {
        listener.update(true);
        say(join(silent(300), speech(2_000)));
        assertEquals(1, spotter.calls.size(), "the head went to the spotter while the utterance went on");
        assertEquals(90 * UtteranceDetector.FRAME_SAMPLES, spotter.calls.get(0).pcm.length());
        spotter.answer(0, true);
        assertEquals(List.of("listening", "woke"), heard.log);
        assertTrue(recognizer.calls.isEmpty(), "transcribing waits for the end of the sentence");
        say(silent(1_000));
        assertEquals(1, recognizer.calls.size());
        recognizer.answer(0, "Lumen, raise shields.");
        assertEquals(List.of("listening", "woke", "order:raise shields."), heard.log);
        assertEquals(1, listener.wakes());
    }

    @Test
    @DisplayName("a short utterance is spotted whole when it ends")
    void shortUtterance() {
        listener.update(true);
        say(join(silent(300), speech(600), silent(1_000)));
        assertEquals(1, spotter.calls.size());
        spotter.answer(0, true);
        assertEquals(1, recognizer.calls.size(), "already whole, so it is transcribed at once");
        recognizer.answer(0, "Lumen, status.");
        assertEquals("order:status.", heard.last());
    }

    @Test
    @DisplayName("the wake word alone opens a window in which the next sentence is the order, spotted or not")
    void wakeAloneThenOrder() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        assertEquals("awaiting", heard.last());
        say(join(speech(1_200), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "the order is not given to the spotter");
        assertEquals(2, recognizer.calls.size());
        recognizer.answer(1, "Raise shields.");
        assertEquals("order:Raise shields.", heard.last());
    }

    @Test
    @DisplayName("\"Lumen … raise shields\": an order said while the name alone is still being checked is kept")
    void orderSaidWhileTheNameIsChecked() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(800)));
        assertEquals(1, spotter.calls.size(), "\"Lumen\" is being spotted");
        say(join(speech(800), silent(800)));
        assertEquals(1, spotter.calls.size(), "the order ended while the spotter was busy, and is held");
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        assertEquals(2, recognizer.calls.size(), "the held order is transcribed at once, as the follow-up");
        recognizer.answer(1, "Raise shields.");
        assertEquals("order:Raise shields.", heard.last());
    }

    @Test
    @DisplayName("a held utterance is dropped when what was being checked was not the wake word alone")
    void heldIsDroppedOtherwise() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(800)));
        say(join(speech(800), silent(800)));
        spotter.answer(0, false);
        assertTrue(recognizer.calls.isEmpty(), "nothing is transcribed");
        say(join(silent(300), speech(600), silent(1_000)));
        assertEquals(2, spotter.calls.size(), "the next sentence must wake Lumen itself");
        spotter.answer(1, true);
        recognizer.answer(0, "Lumen, status.");
        assertEquals(1, recognizer.calls.size());
        assertEquals("order:status.", heard.last());
    }

    @Test
    @DisplayName("a sentence that begins inside the window is the order, though it is heard after the window ends")
    void windowIsJudgedByTheStart() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        clock.addAndGet(WakeWordListener.FOLLOW_UP_MILLIS - 1_000);
        say(join(speech(2_500), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "not given to the spotter");
        assertEquals(2, recognizer.calls.size(), "transcribed as the order");
    }

    @Test
    @DisplayName("the window closes after six seconds")
    void followUpExpires() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        clock.addAndGet(WakeWordListener.FOLLOW_UP_MILLIS + 1);
        say(join(speech(800), silent(1_000)));
        assertEquals(2, spotter.calls.size(), "after the window a sentence must wake Lumen again");
        assertEquals(1, recognizer.calls.size());
    }

    @Test
    @DisplayName("an utterance the spotter does not hear the wake word in is never transcribed")
    void notHeard() {
        listener.update(true);
        say(join(silent(300), speech(800), silent(1_000)));
        spotter.answer(0, false);
        assertTrue(recognizer.calls.isEmpty());
        assertEquals(List.of("listening"), heard.log);
    }

    @Test
    @DisplayName("a detection the transcript does not confirm is a false wake; three in a minute rest it 30 s")
    void falseWakes() {
        listener.update(true);
        for (int i = 0; i < WakeWordListener.FALSE_WAKE_LIMIT; i++) {
            say(join(silent(300), speech(800), silent(1_000)));
            spotter.answer(i, true);
            recognizer.answer(i, "The luminous nebula is beautiful.");
        }
        assertEquals(WakeWordListener.FALSE_WAKE_LIMIT, listener.falseWakes());
        assertTrue(heard.log.stream().noneMatch(line -> line.startsWith("order:")),
                "no stranger's sentence is an order");
        assertTrue(heard.last().startsWith("notice:The wake word woke 3 times"), heard.last());
        assertTrue(listener.status().startsWith("paused after false wakes"), listener.status());
        say(join(speech(800), silent(1_000)));
        assertEquals(WakeWordListener.FALSE_WAKE_LIMIT, spotter.calls.size(), "nothing is spotted while it rests");
        clock.addAndGet(WakeWordListener.COOLDOWN_MILLIS);
        say(join(silent(300), speech(800), silent(1_000)));
        assertEquals(WakeWordListener.FALSE_WAKE_LIMIT + 1, spotter.calls.size(), "it listens again after the rest");
    }

    @Test
    @DisplayName("nothing is listened to while Lumen speaks, nor for 800 ms after: Lumen cannot wake itself")
    void ownVoice() {
        listener.update(true);
        speaking.set(true);
        say(join(silent(300), speech(2_000), silent(1_000)));
        assertTrue(spotter.calls.isEmpty(), "Lumen's own \"Lumen\" is never spotted");
        assertEquals("not listening while Lumen speaks (0 heard, 0 false wakes ignored)", listener.status());
        speaking.set(false);
        say(join(speech(600), silent(200)));
        assertTrue(spotter.calls.isEmpty(), "the echo after it is not heard either");
        say(join(silent(300), speech(600), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "the player is heard again once the room is quiet");
    }

    @Test
    @DisplayName("an utterance Lumen starts speaking over is dropped, its spotting cancelled")
    void speakingOverAnUtterance() {
        listener.update(true);
        say(join(silent(300), speech(2_000)));
        assertEquals(1, spotter.calls.size());
        speaking.set(true);
        say(speech(100));
        assertTrue(spotter.calls.get(0).cancel.cancelled());
        spotter.answer(0, true);
        speaking.set(false);
        clock.addAndGet(WakeWordListener.SELF_TAIL_MILLIS);
        say(silent(1_000));
        assertTrue(recognizer.calls.isEmpty(), "nothing of it is transcribed");
        assertEquals(List.of("listening"), heard.log);
    }

    @Test
    @DisplayName("turning it off cancels work in flight, and an answer arriving after is dropped")
    void disableCancels() {
        listener.update(true);
        say(join(silent(300), speech(600), silent(1_000)));
        spotter.answer(0, true);
        listener.update(false);
        assertTrue(recognizer.calls.get(0).cancel.cancelled(), "the transcription was cancelled");
        recognizer.answer(0, "Lumen, self destruct.");
        assertTrue(heard.log.stream().noneMatch(line -> line.startsWith("order:")));
        assertEquals(1, microphone.stops);
    }

    @Test
    @DisplayName("one spotter at a time, at least 1.5 s apart: a second utterance while one is checked is let go")
    void bounded() {
        listener.update(true);
        say(join(silent(300), speech(600), silent(800)));
        say(join(speech(600), silent(800)));
        assertEquals(1, spotter.calls.size(), "the second utterance found the spotter busy");
        spotter.answer(0, false);
        say(join(speech(600), silent(800)));
        assertEquals(2, spotter.calls.size());
    }

    @Test
    @DisplayName("a microphone that will not open is reported once and tried again every 30 s, and its return is said")
    void microphoneFailure() {
        microphone.refuse = "no microphone opened at 16, 44.1 or 48 kHz";
        listener.update(true);
        listener.update(true);
        assertEquals(1, microphone.starts, "not retried at once");
        assertEquals(1, heard.log.size());
        assertTrue(heard.last().startsWith("notice:The wake word is not listening: no microphone"), heard.last());
        assertTrue(listener.status().startsWith("not listening: no microphone"), listener.status());
        clock.addAndGet(WakeWordListener.RETRY_MILLIS);
        listener.update(true);
        assertEquals(2, microphone.starts);
        assertEquals(1, heard.log.size(), "the same failure is not reported again");
        microphone.refuse = null;
        clock.addAndGet(WakeWordListener.RETRY_MILLIS);
        listener.update(true);
        assertTrue(listener.listening());
        assertEquals(List.of("notice:The wake word is listening again.", "listening"), heard.log.subList(1, 3));
    }

    @Test
    @DisplayName("a pause for push-to-talk keeps a failure's backoff; only turning the wake word off forgets it")
    void backoffSurvivesAPause() {
        microphone.refuse = "the device is busy";
        listener.update(true, true);
        listener.update(false, true);
        listener.update(true, true);
        assertEquals(1, microphone.starts, "a press of push-to-talk does not retry at once");
        assertEquals(1, heard.log.size(), "nor report the failure again");
        listener.update(false, false);
        assertEquals("off", listener.status());
        listener.update(true, true);
        assertEquals(2, microphone.starts, "turned off and on again, it tries at once");
        assertEquals(2, heard.log.size(), "and says so again");
    }

    @Test
    @DisplayName("a microphone unplugged while listening closes the capture and is tried again later")
    void microphoneStops() {
        listener.update(true);
        microphone.capturing = false;
        listener.update(true);
        assertFalse(listener.listening());
        assertEquals(1, microphone.stops);
        assertTrue(heard.last().contains("the microphone stopped"), heard.last());
        listener.update(true);
        assertEquals(1, microphone.starts, "it waits before trying again");
    }

    @Test
    @DisplayName("a spotter that fails three times in a row closes the microphone until it is tried again")
    void spotterFailures() {
        listener.update(true);
        for (int i = 0; i < WakeWordListener.SPOTTER_FAILURE_LIMIT; i++) {
            clock.addAndGet(WakeWordListener.MIN_SPOT_GAP_MILLIS);
            say(join(silent(300), speech(600), silent(1_000)));
            spotter.fail(i, new IOException("the wake-word spotter exited 1: no model"));
        }
        assertEquals(3, heard.log.size(), "the first failure and the stop are each reported once: " + heard.log);
        assertTrue(heard.log.get(1).startsWith("notice:The wake-word spotter failed: "), heard.log.get(1));
        assertTrue(heard.log.get(2).contains("not listening: the wake-word spotter failed 3 times"), heard.log.get(2));
        assertFalse(listener.listening());
        listener.update(true);
        assertEquals(1, microphone.stops, "the capture was closed outside the listener's lock");
    }

    @Test
    @DisplayName("shutting down closes the microphone for good")
    void shutdown() {
        listener.update(true);
        listener.shutdown();
        assertEquals(1, microphone.stops);
        listener.update(true);
        assertEquals(1, microphone.starts, "it never opens again");
    }

    @Test
    @DisplayName("frames from a capture that was stopped are ignored")
    void staleFrames() {
        listener.update(true);
        MicrophoneCapture.FrameSink old = microphone.sink;
        listener.update(false);
        listener.update(true);
        old.frames(join(silent(300), speech(600), silent(1_000)));
        assertTrue(spotter.calls.isEmpty());
    }

    /** Feeds audio in 50 ms reads, as the capture does, moving the clock with it. */
    private void say(short[] audio) {
        for (int at = 0; at < audio.length; at += 800) {
            clock.addAndGet(50);
            microphone.sink.frames(java.util.Arrays.copyOfRange(audio, at, Math.min(audio.length, at + 800)));
        }
    }

    private static final class FakeMicrophone implements WakeWordListener.Microphone {
        MicrophoneCapture.FrameSink sink;
        String refuse;
        boolean capturing = true;
        int starts;
        int stops;

        @Override
        public AudioAvailability start(MicrophoneCapture.FrameSink frames) {
            starts++;
            if (refuse != null) {
                return AudioAvailability.unavailable(refuse);
            }
            sink = frames;
            capturing = true;
            return AudioAvailability.ready();
        }

        @Override
        public boolean capturing() {
            return capturing;
        }

        @Override
        public void stop() {
            stops++;
        }
    }

    /** Calls to a spotter or a recognizer, answered by the test. */
    private static final class Calls<T> {
        record Call<T>(Pcm pcm, CancelToken cancel, CompletableFuture<T> answer) {
        }

        final List<Call<T>> calls = new ArrayList<>();

        CompletableFuture<T> call(Pcm pcm, CancelToken cancel) {
            Call<T> call = new Call<>(pcm, cancel, new CompletableFuture<>());
            calls.add(call);
            return call.answer;
        }

        void answer(int index, T value) {
            calls.get(index).answer.complete(value);
        }

        void fail(int index, Throwable failure) {
            calls.get(index).answer.completeExceptionally(failure);
        }
    }

    private static final class Heard implements WakeWordListener.Events {
        final List<String> log = new ArrayList<>();

        @Override
        public void listening() {
            log.add("listening");
        }

        @Override
        public void woke() {
            log.add("woke");
        }

        @Override
        public void awaiting() {
            log.add("awaiting");
        }

        @Override
        public void order(String text) {
            log.add("order:" + text);
        }

        @Override
        public void notice(String text) {
            log.add("notice:" + text);
        }

        String last() {
            return log.get(log.size() - 1);
        }
    }
}
