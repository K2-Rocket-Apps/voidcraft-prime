package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeMicrophoneLine;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MicrophoneCaptureTest {

    @Test
    @DisplayName("16 kHz mono is asked for first and, when it opens, the recording is handed over sample for sample")
    void sixteenKilohertzFirst() throws Exception {
        short[] speech = VoiceFakes.tone(16_000, 220, 0.4, 8_000);
        Microphones microphones = new Microphones(16_000, 1, VoiceFakes.frames(speech), 640);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        assertTrue(capture.start().available());
        assertTrue(capture.capturing());
        VoiceFakes.await(() -> microphones.line != null && microphones.line.deliveredAllButTail(), "it has read");
        Pcm heard = capture.stop();
        assertEquals(16_000, heard.sampleRate());
        assertArrayEquals(speech, heard.samples(), "every sample, the tail the line held at release included");
        AudioFormat first = microphones.asked.get(0);
        assertEquals(16_000f, first.getSampleRate());
        assertEquals(1, first.getChannels());
        assertEquals(16, first.getSampleSizeInBits());
        assertFalse(first.isBigEndian());
        assertEquals(AudioFormat.Encoding.PCM_SIGNED, first.getEncoding());
        assertTrue(microphones.line.closed, "the device is released on release of the key");
        assertFalse(capture.capturing());
    }

    @Test
    @DisplayName("a device that opens only at 44.1 kHz is recorded there and resampled to 16 kHz")
    void fallsBackAndResamples() throws Exception {
        short[] speech = VoiceFakes.tone(44_100, 440, 0.4, 44_100);
        Microphones microphones = new Microphones(44_100, 1, VoiceFakes.frames(speech), 0);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        assertTrue(capture.start().available());
        VoiceFakes.await(() -> microphones.line.deliveredAllButTail(), "it has read");
        Pcm heard = capture.stop();
        assertEquals(16_000, heard.sampleRate());
        assertEquals(16_000, heard.length(), "one second in, one second out");
        assertEquals(0.4, VoiceFakes.amplitudeAt(heard.samples(), 16_000, 440), 0.01, "the tone survives");
        assertEquals(16_000f, microphones.asked.get(0).getSampleRate(), "16 kHz was tried first");
        assertEquals(44_100f, microphones.asked.get(1).getSampleRate());
    }

    @Test
    @DisplayName("a device with no mono mode is recorded in stereo and mixed down")
    void stereoOnly() throws Exception {
        short[] left = new short[1_600];
        short[] right = new short[1_600];
        java.util.Arrays.fill(left, (short) 3_000);
        java.util.Arrays.fill(right, (short) 1_000);
        Microphones microphones = new Microphones(16_000, 2, VoiceFakes.frames(left, right), 0);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        assertTrue(capture.start().available());
        VoiceFakes.await(() -> microphones.line.deliveredAllButTail(), "it has read");
        Pcm heard = capture.stop();
        assertEquals(1_600, heard.length());
        for (int i = 0; i < heard.length(); i++) {
            assertEquals(2_000, heard.sample(i));
        }
        assertEquals(4, microphones.asked.size(), "16, 44.1 and 48 kHz mono were refused before 16 kHz stereo");
    }

    @Test
    @DisplayName("a held key is honoured for 30 seconds and no more")
    void thirtySecondLimit() throws Exception {
        short[] longSpeech = VoiceFakes.tone(16_000, 200, 0.3, 16_000 * 31);
        Microphones microphones = new Microphones(16_000, 1, VoiceFakes.frames(longSpeech), 0);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        assertTrue(capture.start().available());
        VoiceFakes.await(capture::limitReached, "the limit is reached");
        assertFalse(capture.capturing(), "capture stopped itself");
        Pcm heard = capture.stop();
        assertEquals(16_000 * 30, heard.length());
        assertEquals(MicrophoneCapture.MAX_MILLIS, heard.durationMillis());
        assertTrue(capture.limitReached(), "the recording says it was cut");
    }

    @Test
    @DisplayName("the meter reads the loudness of what was just heard, and falls to zero on release")
    void level() throws Exception {
        short[] square = new short[16_000];
        for (int i = 0; i < square.length; i++) {
            square[i] = (short) ((i / 20) % 2 == 0 ? 16_384 : -16_384);
        }
        Microphones microphones = new Microphones(16_000, 1, VoiceFakes.frames(square), 0);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        assertTrue(capture.start().available());
        VoiceFakes.await(() -> microphones.line.deliveredAllButTail(), "it has read");
        assertEquals(0.5, capture.level(), 1e-3);
        capture.stop();
        assertEquals(0.0, capture.level());
    }

    @Test
    @DisplayName("no microphone is reported as unavailable with the reason, never thrown")
    void noMicrophone() {
        for (Throwable refusal : List.<Throwable>of(new LineUnavailableException("device busy"),
                new IllegalArgumentException("No line matching interface TargetDataLine is supported."),
                new UnsatisfiedLinkError("no jsound in java.library.path"))) {
            MicrophoneCapture capture = new MicrophoneCapture(format -> {
                if (refusal instanceof LineUnavailableException unavailable) {
                    throw unavailable;
                }
                if (refusal instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw (Error) refusal;
            });
            AudioAvailability availability = capture.start();
            assertFalse(availability.available());
            assertTrue(availability.reason().contains(refusal.getMessage()), availability.reason());
            assertTrue(availability.reason().startsWith("no microphone opened"), availability.reason());
            assertFalse(capture.capturing());
            assertEquals(Pcm.empty(16_000), capture.stop());
        }
    }

    @Test
    @DisplayName("stopping when nothing is recording hands over an empty recording, and starting twice keeps one")
    void idempotent() throws Exception {
        Microphones microphones = new Microphones(16_000, 1, VoiceFakes.frames(new short[3_200]), 0);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        assertEquals(Pcm.empty(16_000), capture.stop());
        assertTrue(capture.start().available());
        assertTrue(capture.start().available());
        assertEquals(1, microphones.opened, "a second press while held opens no second line");
        VoiceFakes.await(() -> microphones.line.deliveredAllButTail(), "it has read");
        assertEquals(3_200, capture.stop().length());
        assertEquals(Pcm.empty(16_000), capture.stop());
    }

    @Test
    @DisplayName("a continuous capture hands every read to its sink at 16 kHz and keeps nothing")
    void streams() throws Exception {
        short[] speech = VoiceFakes.tone(48_000, 440, 0.4, 48_000);
        Microphones microphones = new Microphones(48_000, 1, VoiceFakes.frames(speech), 0);
        MicrophoneCapture capture = new MicrophoneCapture(microphones);
        java.util.List<short[]> reads = new CopyOnWriteArrayList<>();
        assertTrue(capture.stream(reads::add).available());
        assertTrue(capture.capturing());
        VoiceFakes.await(() -> reads.stream().mapToInt(read -> read.length).sum() >= 16_000, "a second has arrived");
        assertEquals(Pcm.empty(16_000), capture.stop(), "a stream keeps nothing to hand over");
        short[] joined = new short[reads.stream().mapToInt(read -> read.length).sum()];
        int at = 0;
        for (short[] read : reads) {
            System.arraycopy(read, 0, joined, at, read.length);
            at += read.length;
        }
        assertEquals(16_000, joined.length, "one second in, one second out, read by read");
        assertEquals(0.4, VoiceFakes.amplitudeAt(joined, 16_000, 440), 0.02, "the tone survives the reads");
        assertTrue(microphones.line.closed);
        assertFalse(capture.capturing());
    }

    @Test
    @DisplayName("a continuous capture whose device fails stops reporting that it captures")
    void streamDeviceFails() throws Exception {
        MicrophoneCapture capture = new MicrophoneCapture(format -> new MicrophoneCapture.CaptureLine() {
            @Override
            public void start() {
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                throw new IllegalStateException("unplugged");
            }

            @Override
            public int available() {
                return 0;
            }

            @Override
            public void stop() {
            }

            @Override
            public void close() {
            }
        });
        assertTrue(capture.stream(frames -> { }).available());
        VoiceFakes.await(() -> !capture.capturing(), "the failure is seen");
        capture.stop();
    }

    /** Refuses every format but one, and serves recorded frames in that one. */
    private static final class Microphones implements MicrophoneCapture.LineFactory {

        final List<AudioFormat> asked = new CopyOnWriteArrayList<>();
        private final int rate;
        private final int channels;
        private final byte[] audio;
        private final int tail;
        volatile FakeMicrophoneLine line;
        volatile int opened;

        Microphones(int rate, int channels, byte[] audio, int tail) {
            this.rate = rate;
            this.channels = channels;
            this.audio = audio;
            this.tail = tail;
        }

        @Override
        public MicrophoneCapture.CaptureLine open(AudioFormat format) throws LineUnavailableException {
            asked.add(format);
            if ((int) format.getSampleRate() != rate || format.getChannels() != channels) {
                throw new LineUnavailableException("not " + format);
            }
            opened++;
            line = new FakeMicrophoneLine(format, audio, tail);
            return line;
        }
    }
}
