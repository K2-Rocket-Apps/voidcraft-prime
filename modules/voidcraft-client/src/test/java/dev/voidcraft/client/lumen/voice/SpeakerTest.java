package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.voice.Speaker.Outcome;
import dev.voidcraft.client.lumen.voice.Speaker.Reply;
import dev.voidcraft.client.lumen.voice.Speaker.Subtitle;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeSpeakers;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.LineUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpeakerTest {

    private static final VoiceSettings ON = VoiceSettings.defaults().withEnabled(true).withVolume(1.0);

    private final FakeSpeakers speakers = new FakeSpeakers();
    private final AudioPlayer player = new AudioPlayer(speakers);
    private final FakeSynthesizer synthesizer = new FakeSynthesizer();
    private final List<Subtitle> captions = new CopyOnWriteArrayList<>();
    private final AtomicLong clock = new AtomicLong(1_000);
    private final Speaker speaker = new Speaker(synthesizer, player, captions::add, clock::get);

    @AfterEach
    void close() {
        player.close();
    }

    @Test
    @DisplayName("a reply is spoken sentence by sentence, each captioned with its start and length as it plays")
    void sentenceBySentence() throws Exception {
        assertFalse(speaker.speaking());
        Reply reply = speaker.speak("**Shields** are up. Hull is at 60%.", ON);
        assertTrue(speaker.speaking(), "speaking from the moment a reply is asked for");
        Request first = synthesizer.next();
        assertEquals("Shields are up.", first.text);
        assertEquals(ON, first.settings);
        short[] one = VoiceFakes.tone(24_000, 200, 0.5, 12_000);
        first.clip.complete(new Pcm(24_000, one));
        Request second = synthesizer.next();
        assertEquals("Hull is at sixty percent.", second.text);
        clock.set(1_500);
        short[] two = VoiceFakes.tone(24_000, 300, 0.5, 6_000);
        second.clip.complete(new Pcm(24_000, two));
        assertEquals(new Speaker.Result(Outcome.SPOKEN, ""), reply.done().get(5, TimeUnit.SECONDS));
        assertFalse(speaker.speaking(), "and not once the last sentence has played");
        assertEquals(2, captions.size());
        assertEquals(new Subtitle(reply.id(), 0, "Shields are up.", captions.get(0).startMillis(), 500),
                captions.get(0));
        assertEquals(new Subtitle(reply.id(), 1, "Hull is at sixty percent.", captions.get(1).startMillis(), 250),
                captions.get(1));
        for (Subtitle caption : captions) {
            long start = caption.startMillis();
            assertTrue(start == 1_000 || start == 1_500, "timed by the speaker's own clock: " + start);
        }
        short[] expected = new short[one.length + two.length];
        System.arraycopy(one, 0, expected, 0, one.length);
        System.arraycopy(two, 0, expected, one.length, two.length);
        assertArrayEquals(expected, speakers.samples(), "both sentences, in order, nothing else");
    }

    @Test
    @DisplayName("the second sentence is synthesized while the first is still playing")
    void pipelined() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        speakers.gate = gate;
        Reply reply = speaker.speak("First sentence here. Second sentence here.", ON);
        synthesizer.next().clip.complete(new Pcm(24_000, new short[24_000]));
        VoiceFakes.await(() -> !speakers.opened.isEmpty(), "the first clip reaches the line");
        assertTrue(speakers.opened.get(0).firstWrite.await(5, TimeUnit.SECONDS));
        Request second = synthesizer.next();
        assertEquals("Second sentence here.", second.text);
        assertEquals(0, speakers.opened.get(0).bytes().length, "the first sentence has not finished playing");
        assertFalse(reply.done().isDone());
        second.clip.complete(new Pcm(24_000, new short[2_400]));
        gate.countDown();
        assertEquals(Outcome.SPOKEN, reply.done().get(5, TimeUnit.SECONDS).outcome());
    }

    @Test
    @DisplayName("a new reply stops the old at once, and a late sentence of the old one is never heard")
    void newReplyReplacesOld() throws Exception {
        synthesizer.honourCancel = false;
        speakers.gate = new CountDownLatch(1);
        Reply old = speaker.speak("Old one. Old two.", ON);
        Request oldFirst = synthesizer.next();
        oldFirst.clip.complete(new Pcm(24_000, VoiceFakes.tone(24_000, 200, 0.5, 24_000)));
        Request oldSecond = synthesizer.next();
        VoiceFakes.await(() -> !speakers.opened.isEmpty(), "the old reply reaches the line");
        assertTrue(speakers.opened.get(0).firstWrite.await(5, TimeUnit.SECONDS), "the old reply is playing");
        speakers.gate = null;
        Reply fresh = speaker.speak("New reply.", ON);
        assertEquals(Outcome.CANCELLED, old.done().get(5, TimeUnit.SECONDS).outcome());
        assertTrue(oldSecond.cancel.cancelled(), "the old reply's synthesizer was told to stop");
        assertTrue(speakers.opened.get(0).wasStopped(), "the old sound was cut");
        Request freshFirst = synthesizer.next();
        assertEquals("New reply.", freshFirst.text);
        oldSecond.clip.complete(new Pcm(24_000, VoiceFakes.tone(24_000, 900, 0.5, 2_400)));
        short[] heard = VoiceFakes.tone(24_000, 400, 0.5, 2_400);
        freshFirst.clip.complete(new Pcm(24_000, heard));
        assertEquals(Outcome.SPOKEN, fresh.done().get(5, TimeUnit.SECONDS).outcome());
        assertArrayEquals(heard, speakers.samples(), "only the new reply was ever written to a line");
        assertTrue(captions.stream().noneMatch(caption -> caption.text().startsWith("Old two")));
    }

    @Test
    @DisplayName("cancel stops the reply and its synthesizer")
    void cancel() throws Exception {
        speakers.gate = new CountDownLatch(1);
        Reply reply = speaker.speak("One. Two. Three.", ON);
        Request first = synthesizer.next();
        first.clip.complete(new Pcm(24_000, new short[24_000]));
        VoiceFakes.await(() -> !speakers.opened.isEmpty(), "the first clip reaches the line");
        assertTrue(speakers.opened.get(0).firstWrite.await(5, TimeUnit.SECONDS));
        assertTrue(speaker.speaking());
        speaker.cancel();
        assertFalse(speaker.speaking());
        assertEquals(Outcome.CANCELLED, reply.done().get(5, TimeUnit.SECONDS).outcome());
        assertTrue(first.cancel.cancelled());
        assertTrue(speakers.opened.get(0).wasStopped());
        speaker.cancel();
    }

    @Test
    @DisplayName("speech off speaks nothing, and a reply with nothing speakable says so")
    void disabledAndEmpty() throws Exception {
        Reply off = speaker.speak("Shields up.", VoiceSettings.defaults());
        assertEquals(Outcome.DISABLED, off.done().get(1, TimeUnit.SECONDS).outcome());
        Reply nothing = speaker.speak("```\ncode only\n```", ON);
        assertEquals(Outcome.NOTHING_TO_SAY, nothing.done().get(1, TimeUnit.SECONDS).outcome());
        assertNull(synthesizer.requests.poll(100, TimeUnit.MILLISECONDS));
    }

    @Test
    @DisplayName("a preview speaks the sample line in the chosen voice even while speech is off")
    void preview() throws Exception {
        VoiceSettings george = VoiceSettings.defaults().withVoice("bm_george").withSpeed(1.5);
        Reply reply = speaker.preview(george);
        Request first = synthesizer.next();
        assertEquals("This is Lumen.", first.text);
        assertEquals("bm_george", first.settings.voiceId());
        assertEquals(1.5, first.settings.speed());
        first.clip.complete(new Pcm(24_000, new short[240]));
        Request second = synthesizer.next();
        assertEquals("All systems are ready, captain.", second.text);
        second.clip.complete(new Pcm(24_000, new short[240]));
        assertEquals(Outcome.SPOKEN, reply.done().get(5, TimeUnit.SECONDS).outcome());
    }

    @Test
    @DisplayName("with captions off the reply is heard but no caption is sent")
    void captionsOff() throws Exception {
        Reply reply = speaker.speak("Quiet captions.", ON.withSubtitles(false));
        synthesizer.next().clip.complete(new Pcm(24_000, new short[2_400]));
        assertEquals(Outcome.SPOKEN, reply.done().get(5, TimeUnit.SECONDS).outcome());
        assertTrue(captions.isEmpty());
        assertEquals(2_400, speakers.samples().length);
    }

    @Test
    @DisplayName("a synthesizer failure ends the reply as failed with its reason, and nothing more is synthesized")
    void synthesizerFails() throws Exception {
        Reply reply = speaker.speak("One. Two.", ON);
        synthesizer.next().clip.completeExceptionally(new IOException("the speech synthesizer exited 1: no model"));
        Speaker.Result result = reply.done().get(5, TimeUnit.SECONDS);
        assertEquals(Outcome.FAILED, result.outcome());
        assertTrue(result.detail().contains("no model"), result.detail());
        assertNull(synthesizer.requests.poll(100, TimeUnit.MILLISECONDS));
    }

    @Test
    @DisplayName("no output device ends the reply as unavailable with the device's reason")
    void noDevice() throws Exception {
        speakers.refusal = new LineUnavailableException("device busy");
        Reply reply = speaker.speak("One. Two.", ON);
        Request first = synthesizer.next();
        first.clip.complete(new Pcm(24_000, new short[240]));
        Speaker.Result result = reply.done().get(5, TimeUnit.SECONDS);
        assertEquals(Outcome.UNAVAILABLE, result.outcome());
        assertTrue(result.detail().contains("device busy"), result.detail());
        assertTrue(first.cancel.cancelled(), "the rest of the reply is not synthesized for nobody");
    }

    /** One synthesis asked for. */
    private static final class Request {

        final String text;
        final VoiceSettings settings;
        final CancelToken cancel;
        final CompletableFuture<Pcm> clip = new CompletableFuture<>();

        Request(String text, VoiceSettings settings, CancelToken cancel) {
            this.text = text;
            this.settings = settings;
            this.cancel = cancel;
        }
    }

    /** A synthesizer whose clips the test hands over, and which fails a clip when its token is cancelled. */
    private static final class FakeSynthesizer implements SpeechSynthesizer {

        final BlockingQueue<Request> requests = new LinkedBlockingQueue<>();
        volatile boolean honourCancel = true;

        @Override
        public CompletableFuture<Pcm> synthesize(String text, VoiceSettings settings, CancelToken cancel) {
            Request request = new Request(text, settings, cancel);
            requests.add(request);
            if (honourCancel) {
                cancel.onCancel(() -> request.clip.completeExceptionally(new CancelToken.CancelledException()));
            }
            return request.clip;
        }

        Request next() throws InterruptedException {
            Request request = requests.poll(5, TimeUnit.SECONDS);
            assertNotNull(request, "a synthesis was asked for");
            return request;
        }
    }
}
