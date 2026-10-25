package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.voice.AudioPlayer.Outcome;
import dev.voidcraft.client.lumen.voice.AudioPlayer.Playback;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeSpeakerLine;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeSpeakers;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.LineUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AudioPlayerTest {

    private final FakeSpeakers speakers = new FakeSpeakers();
    private final AudioPlayer player = new AudioPlayer(speakers);

    @AfterEach
    void close() {
        player.close();
    }

    @Test
    @DisplayName("volume scales the samples, rounding, and a gain past 1 clamps at 16 bits instead of wrapping")
    void scaling() {
        short[] samples = {1_000, -1_000, Short.MAX_VALUE, Short.MIN_VALUE, 3};
        assertArrayEquals(new short[] {500, -500, 16_384, -16_384, 2}, AudioPlayer.scale(samples, 0.5));
        assertArrayEquals(new short[] {0, 0, 0, 0, 0}, AudioPlayer.scale(samples, 0.0));
        assertArrayEquals(samples, AudioPlayer.scale(samples, 1.0));
        assertArrayEquals(new short[] {2_000, -2_000, Short.MAX_VALUE, Short.MIN_VALUE, 6},
                AudioPlayer.scale(samples, 2.0));
        assertThrows(IllegalArgumentException.class, () -> AudioPlayer.scale(samples, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> AudioPlayer.scale(samples, -0.1));
        Pcm clip = new Pcm(24_000, samples);
        assertThrows(IllegalArgumentException.class, () -> player.play(clip, 1.01));
    }

    @Test
    @DisplayName("a tap is given each clip as it starts, labelled, at the volume it is played at")
    void tap() throws Exception {
        List<String> labels = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<Pcm> clips = new java.util.concurrent.CopyOnWriteArrayList<>();
        player.play(new Pcm(24_000, new short[] {1, 2}), 1.0).finished().get(5, TimeUnit.SECONDS);
        player.tap((label, played) -> {
            labels.add(label);
            clips.add(played);
        });
        short[] chime = VoiceFakes.tone(24_000, 1_000, 0.5, 2_400);
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, chime), 0.5, "chime").finished()
                .get(5, TimeUnit.SECONDS));
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, chime), 1.0).finished().get(5, TimeUnit.SECONDS));
        assertEquals(List.of("chime", "clip"), labels, "only clips played while it was set, unlabelled ones as clip");
        assertArrayEquals(AudioPlayer.scale(chime, 0.5), clips.get(0).samples());
        player.tap((label, played) -> {
            throw new IllegalStateException("a broken tap");
        });
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, chime), 1.0, "speech-1-0").finished()
                .get(5, TimeUnit.SECONDS), "a tap that throws does not stop the clip");
    }

    @Test
    @DisplayName("queued clips play back to back on one line, at the volume, and the last is drained")
    void backToBack() throws Exception {
        short[] first = VoiceFakes.tone(24_000, 300, 0.5, 4_800);
        short[] second = VoiceFakes.tone(24_000, 500, 0.5, 2_400);
        Playback one = player.play(new Pcm(24_000, first), 0.5);
        Playback two = player.play(new Pcm(24_000, second), 0.5);
        assertEquals(Outcome.PLAYED, one.finished().get(5, TimeUnit.SECONDS));
        assertEquals(Outcome.PLAYED, two.finished().get(5, TimeUnit.SECONDS));
        assertTrue(one.started().isDone() && !one.started().isCancelled());
        assertEquals(1, speakers.opened.size(), "one line for the whole reply");
        FakeSpeakerLine line = speakers.opened.get(0);
        assertTrue(line.started);
        assertTrue(line.drains >= 1, "the last clip was drained so it finished when it was heard");
        assertEquals(24_000f, line.format.getSampleRate());
        assertEquals(1, line.format.getChannels());
        assertEquals(16, line.format.getSampleSizeInBits());
        assertFalse(line.format.isBigEndian());
        short[] expected = new short[first.length + second.length];
        System.arraycopy(AudioPlayer.scale(first, 0.5), 0, expected, 0, first.length);
        System.arraycopy(AudioPlayer.scale(second, 0.5), 0, expected, first.length, second.length);
        assertArrayEquals(expected, speakers.samples(), "both clips, in order, at half volume");
        assertTrue(player.availability().available());
    }

    @Test
    @DisplayName("a clip at another rate gets a line of its own")
    void rateChangeReopens() throws Exception {
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, new short[240]), 1.0).finished()
                .get(5, TimeUnit.SECONDS));
        assertEquals(Outcome.PLAYED, player.play(new Pcm(16_000, new short[160]), 1.0).finished()
                .get(5, TimeUnit.SECONDS));
        assertEquals(2, speakers.opened.size());
        assertTrue(speakers.opened.get(0).closed, "the 24 kHz line was released");
        assertEquals(16_000f, speakers.opened.get(1).format.getSampleRate());
    }

    @Test
    @DisplayName("stop cuts the sound at once and drops what is queued")
    void stopIsImmediate() throws Exception {
        speakers.gate = new CountDownLatch(1);
        Playback playing = player.play(new Pcm(24_000, VoiceFakes.tone(24_000, 300, 0.5, 24_000 * 5)), 1.0);
        Playback queued = player.play(new Pcm(24_000, new short[2_400]), 1.0);
        assertTrue(playing.started().get(5, TimeUnit.SECONDS) == null);
        assertTrue(speakers.opened.get(0).firstWrite.await(5, TimeUnit.SECONDS), "the first write is under way");
        long before = System.nanoTime();
        player.stop();
        assertEquals(Outcome.STOPPED, playing.finished().get(1, TimeUnit.SECONDS));
        assertEquals(Outcome.STOPPED, queued.finished().get(1, TimeUnit.SECONDS));
        assertTrue(System.nanoTime() - before < TimeUnit.SECONDS.toNanos(1), "stopped within a second");
        assertTrue(queued.started().isCancelled(), "the dropped clip never started");
        FakeSpeakerLine line = speakers.opened.get(0);
        assertTrue(line.wasStopped());
        VoiceFakes.await(() -> line.closed, "the stopped line is closed");
        speakers.gate = null;
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, new short[240]), 1.0).finished()
                .get(5, TimeUnit.SECONDS), "the player plays again after a stop");
    }

    @Test
    @DisplayName("no output device is reported as unavailable with the reason, never thrown")
    void noDevice() throws Exception {
        for (Throwable refusal : List.<Throwable>of(new LineUnavailableException("device busy"),
                new IllegalArgumentException("No line matching interface SourceDataLine is supported."),
                new UnsatisfiedLinkError("no jsound in java.library.path"))) {
            speakers.refusal = refusal;
            Playback playback = player.play(new Pcm(24_000, new short[240]), 0.8);
            assertEquals(Outcome.UNAVAILABLE, playback.finished().get(5, TimeUnit.SECONDS));
            assertTrue(playback.started().isCancelled());
            assertFalse(player.availability().available());
            assertTrue(player.availability().reason().contains(refusal.getMessage()), player.availability().reason());
            AudioAvailability probed = player.probe(24_000);
            assertFalse(probed.available());
            assertTrue(probed.reason().startsWith("no speaker opened at 24000 Hz mono"), probed.reason());
        }
        speakers.refusal = null;
        assertTrue(player.probe(24_000).available());
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, new short[240]), 0.8).finished()
                .get(5, TimeUnit.SECONDS), "a device that comes back is used");
    }

    @Test
    @DisplayName("the line is released after a while with nothing to play")
    void idleRelease() throws Exception {
        assertEquals(Outcome.PLAYED, player.play(new Pcm(24_000, new short[240]), 1.0).finished()
                .get(5, TimeUnit.SECONDS));
        FakeSpeakerLine line = speakers.opened.get(0);
        assertFalse(line.closed, "kept open for the next sentence");
        VoiceFakes.await(() -> line.closed, "the idle line is closed");
    }

    @Test
    @DisplayName("after close a clip is stopped at once")
    void closed() throws Exception {
        player.close();
        assertEquals(Outcome.STOPPED, player.play(new Pcm(24_000, new short[240]), 1.0).finished()
                .get(1, TimeUnit.SECONDS));
        assertTrue(speakers.opened.isEmpty());
    }
}
