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
import java.util.concurrent.atomic.AtomicReference;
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
    @DisplayName("a short utterance is spotted as soon as it falls quiet, and transcribed whole")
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
        assertEquals("problem:The microphone is unavailable: no microphone could be opened.", heard.last());
        assertTrue(heard.details.get(0).contains("no microphone opened at 16, 44.1 or 48 kHz")
                && heard.details.get(0).contains("tries again every 30 s"), heard.details.toString());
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
        assertEquals("problem:The microphone is unavailable: it stopped delivering sound.", heard.last());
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
        assertEquals("problem:The wake word is unavailable: the speech runtime could not start.", heard.log.get(1));
        assertTrue(heard.details.get(0).contains("exited 1: no model"), "the cause is kept: " + heard.details);
        assertEquals("problem:The wake word is not listening: the wake-word spotter failed 3 times in a row.",
                heard.log.get(2));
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

    @Test
    @DisplayName("Issue #526: the chime's echo starts nothing, and nor does Lumen's acknowledgement")
    void cuesAreNotHeard() {
        AtomicReference<WakeWordListener.Cue> cue = new AtomicReference<>(WakeWordListener.Cue.NONE);
        WakeWordListener cued = cued(cue);
        cued.update(true);
        cue.set(WakeWordListener.Cue.CHIME);
        say(join(silent(300), chime(), silent(1_000)));
        assertTrue(spotter.calls.isEmpty(), "the chime, by its pitch, is not a voice");
        cue.set(WakeWordListener.Cue.SPEECH);
        say(join(silent(300), speech(600), silent(1_000)));
        assertTrue(spotter.calls.isEmpty(), "nothing starts under the acknowledgement");
        cue.set(WakeWordListener.Cue.NONE);
        say(join(silent(300), speech(600), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "the room is heard again after it");
        assertTrue(heard.log.stream().noneMatch(line -> line.startsWith("notice:")),
                "an echo that died away is not reported: " + heard.log);
    }

    @Test
    @DisplayName("a chime that answers the head of a sentence does not cut off the rest of it")
    void chimeMidSentence() {
        AtomicReference<WakeWordListener.Cue> cue = new AtomicReference<>(WakeWordListener.Cue.NONE);
        WakeWordListener cued = cued(cue);
        cued.update(true);
        say(join(silent(300), speech(2_000)));
        spotter.answer(0, true);
        cue.set(WakeWordListener.Cue.CHIME);
        say(join(speech(800), silent(1_000)));
        cue.set(WakeWordListener.Cue.NONE);
        assertEquals(1, recognizer.calls.size(), "the whole sentence, chime and all, is transcribed");
        assertEquals((15 + 140 + 15) * UtteranceDetector.FRAME_SAMPLES, recognizer.calls.get(0).pcm.length(),
                "nothing of it was dropped");
        recognizer.answer(0, "Lumen, raise shields.");
        assertEquals("order:raise shields.", heard.last());
    }

    @Test
    @DisplayName("\"Lumen … raise shields\" begun while the chime sounds is heard from its first word, not clipped")
    void orderBegunDuringTheChime() {
        AtomicReference<WakeWordListener.Cue> cue = new AtomicReference<>(WakeWordListener.Cue.NONE);
        WakeWordListener cued = cued(cue);
        cued.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        assertEquals("woke", heard.last());
        cue.set(WakeWordListener.Cue.CHIME);
        say(join(chime(100), speech(300)));
        cue.set(WakeWordListener.Cue.NONE);
        say(join(speech(700), silent(1_000)));
        recognizer.answer(0, "Lumen.");
        assertEquals(2, recognizer.calls.size(), "the order is transcribed as the follow-up");
        assertTrue(recognizer.calls.get(1).pcm.length() >= (15 + 50 + 15) * UtteranceDetector.FRAME_SAMPLES,
                "all 1,000 ms of it, with the 300 ms before it: the chime cut none of it off");
        recognizer.answer(1, "Lower shields.");
        assertEquals("order:Lower shields.", heard.last());
    }

    @Test
    @DisplayName("an order begun over the acknowledgement is never taken clipped: the player is asked to say it again")
    void orderBegunOverTheAcknowledgement() {
        AtomicReference<WakeWordListener.Cue> cue = new AtomicReference<>(WakeWordListener.Cue.NONE);
        WakeWordListener cued = cued(cue);
        cued.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        assertEquals("awaiting", heard.last());
        cue.set(WakeWordListener.Cue.SPEECH);
        say(join(silent(200), speech(500)));
        cue.set(WakeWordListener.Cue.NONE);
        say(join(speech(500), silent(1_000)));
        assertEquals(1, recognizer.calls.size(), "what was left of it is not transcribed");
        assertEquals("notice:" + WakeWordListener.CLIPPED_NOTICE, heard.last());
        clock.addAndGet(WakeWordListener.FOLLOW_UP_MILLIS - 1_000);
        say(join(speech(800), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "said again inside the window that opened afresh, it is the order");
        assertEquals(2, recognizer.calls.size());
        recognizer.answer(1, "Lower shields.");
        assertEquals("order:Lower shields.", heard.last());
    }

    @Test
    @DisplayName("an order said over Lumen's reply and still being said after it is not taken as it stands")
    void orderBegunOverAReply() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        speaking.set(true);
        say(speech(400));
        speaking.set(false);
        say(join(speech((int) WakeWordListener.SELF_TAIL_MILLIS + 400), silent(1_000)));
        assertEquals(1, recognizer.calls.size(), "the clipped remainder is not transcribed");
        assertEquals("notice:" + WakeWordListener.CLIPPED_NOTICE, heard.last());
    }

    @Test
    @DisplayName("an order kept while the name is checked, begun over Lumen's voice, is not carried out either")
    void heldOrderBegunOverLumen() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        assertEquals(1, recognizer.calls.size(), "\"Lumen\" is being transcribed");
        speaking.set(true);
        say(speech(300));
        speaking.set(false);
        say(join(speech((int) WakeWordListener.SELF_TAIL_MILLIS + 300), silent(1_000)));
        assertFalse(recognizer.calls.get(0).cancel.cancelled(), "a whole utterance being transcribed is kept");
        recognizer.answer(0, "Lumen.");
        assertEquals(1, recognizer.calls.size(), "what was left of the order is not transcribed");
        assertEquals("notice:" + WakeWordListener.CLIPPED_NOTICE, heard.last());
        say(join(silent(300), speech(800), silent(1_000)));
        assertEquals(2, recognizer.calls.size(), "said again, it is the order");
        recognizer.answer(1, "Lower shields.");
        assertEquals("order:Lower shields.", heard.last());
    }

    @Test
    @DisplayName("the window for the order waits while the acknowledgement plays, then runs its six seconds")
    void windowWaitsForTheAcknowledgement() {
        AtomicReference<WakeWordListener.Cue> cue = new AtomicReference<>(WakeWordListener.Cue.NONE);
        WakeWordListener cued = cued(cue);
        cued.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        recognizer.answer(0, "Lumen.");
        assertEquals("awaiting", heard.last());
        cue.set(WakeWordListener.Cue.SPEECH);
        say(silent((int) WakeWordListener.FOLLOW_UP_MILLIS + 1_000));
        cue.set(WakeWordListener.Cue.NONE);
        say(silent(2_000));
        say(join(speech(800), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "still the follow-up: not spotted");
        assertEquals(2, recognizer.calls.size());
        recognizer.answer(1, "Raise shields.");
        assertEquals("order:Raise shields.", heard.last());
    }
    @Test
    @DisplayName("the acknowledgement is not asked for when the player is already giving the order")
    void noAwaitingWhileSpeaking() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        spotter.answer(0, true);
        say(join(silent(200), speech(700)));
        recognizer.answer(0, "Lumen.");
        assertFalse(heard.log.contains("awaiting"), "the player was speaking: " + heard.log);
        say(join(speech(300), silent(1_000)));
        assertEquals(2, recognizer.calls.size(), "what they were saying is the order");
        recognizer.answer(1, "Raise shields.");
        assertEquals("order:Raise shields.", heard.last());
    }

    @Test
    @DisplayName("an order whose head came while the name was checked is still the order once it ends")
    void orderBegunWhileTheNameIsChecked() {
        listener.update(true);
        say(join(silent(300), speech(500), silent(1_000)));
        assertEquals(1, spotter.calls.size());
        spotter.answer(0, true);
        say(join(silent(200), speech(2_200)));
        recognizer.answer(0, "Lumen.");
        say(join(speech(500), silent(1_000)));
        assertEquals(1, spotter.calls.size(), "the order was never given to the spotter");
        assertEquals(2, recognizer.calls.size(), "it was transcribed as the follow-up");
        recognizer.answer(1, "Follow that ship and raise shields.");
        assertEquals("order:Follow that ship and raise shields.", heard.last());
    }

    @Test
    @DisplayName("\"Okay … Lumen, set course\": a pause's early head that is not the name is spotted again, whole")
    void earlyHeadThenTheName() {
        listener.update(true);
        say(join(silent(300), speech(400), silent(400)));
        assertEquals(1, spotter.calls.size(), "\"Okay\" was spotted at the pause");
        say(speech(300));
        spotter.answer(0, false);
        say(silent(1_000));
        assertEquals(2, spotter.calls.size(), "the whole sentence is spotted when it ends, 1.1 s after the first"
                + " spotting: the gap between spottings does not lose it");
        assertTrue(spotter.calls.get(1).pcm.length() > spotter.calls.get(0).pcm.length());
        spotter.answer(1, true);
        recognizer.answer(0, "Okay, Lumen, set course.");
        assertEquals("order:set course.", heard.last());
    }

    @Test
    @DisplayName("one that ended with more in it while its early head was spotted is spotted whole at once")
    void earlyHeadOverrunByTheEnd() {
        listener.update(true);
        say(join(silent(300), speech(400), silent(400), speech(500), silent(1_000)));
        assertEquals(1, spotter.calls.size());
        spotter.answer(0, false);
        assertEquals(2, spotter.calls.size(), "the whole, without waiting for the gap");
        spotter.answer(1, true);
        assertEquals(1, recognizer.calls.size());
        recognizer.answer(0, "The luminous nebula.");
        clock.addAndGet(WakeWordListener.MIN_SPOT_GAP_MILLIS);
        say(join(silent(300), speech(400), silent(1_000)));
        assertEquals(3, spotter.calls.size());
        spotter.answer(2, false);
        assertEquals(3, spotter.calls.size(), "an utterance that only fell quiet is not spotted twice");
    }

    @Test
    @DisplayName("a transcription that fails is reported with its cause, not as \"could not transcribe that\"")
    void transcriptionFailureKeepsItsCause() {
        listener.update(true);
        say(join(silent(300), speech(600), silent(1_000)));
        spotter.answer(0, true);
        recognizer.fail(0, new SherpaProcess.ProgramFailedException("the speech recognizer", 0xC0000005,
                "The requested API version [28] is not available, only API versions [1, 17] are supported in this"
                        + " build. Current ORT Version is: 1.17.1\n"));
        assertEquals("problem:Voice recognition is unavailable: Windows loaded an incompatible onnxruntime.dll.",
                heard.last());
        assertTrue(heard.details.get(0).contains("1.17.1"), heard.details.toString());
    }

    @Test
    @DisplayName("a capture that has heard only digital silence for a minute says so on the status line")
    void silentMicrophoneStatus() {
        listener.update(true);
        say(silent(5_000));
        assertTrue(listener.status().startsWith("listening for"), listener.status());
        clock.addAndGet(WakeWordListener.SILENT_MICROPHONE_MILLIS);
        say(silent(100));
        assertTrue(listener.status().contains("heard only silence"), listener.status());
        say(join(speech(100), silent(100)));
        assertTrue(listener.status().startsWith("listening for"), "any sound clears it: " + listener.status());
    }

    private WakeWordListener cued(AtomicReference<WakeWordListener.Cue> cue) {
        return new WakeWordListener(microphone, spotter::call, recognizer::call, speaking::get, cue::get,
                clock::get, heard, new UtteranceDetector());
    }

    /** The chime as the microphone hears it, loud: its two notes, at 16 kHz. */
    private static short[] chime() {
        return chime(Chime.FIRST_MILLIS + Chime.SECOND_MILLIS);
    }

    private static short[] chime(int millis) {
        int first = Math.min(millis, Chime.FIRST_MILLIS);
        int rate = UtteranceDetector.SAMPLE_RATE;
        return join(VoiceFakes.tone(rate, Chime.FIRST_HZ, 0.4, rate * first / 1000),
                VoiceFakes.tone(rate, Chime.SECOND_HZ, 0.4, rate * (millis - first) / 1000));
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
        final List<String> details = new ArrayList<>();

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

        @Override
        public void problem(VoiceProblem problem) {
            log.add("problem:" + problem.headline());
            details.add(problem.detail());
        }

        String last() {
            return log.get(log.size() - 1);
        }
    }
}
