package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #526's developer seams: a WAV heard as the microphone, at real-time pace, and a tee of every clip played. */
class DevAudioTest {

    private static final AudioFormat MONO_16K = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 16_000, 16, 1, 2,
            16_000, false);

    @TempDir
    Path temp;

    @Test
    @DisplayName("the WAV is delivered no faster than it plays, then silence, and a stop ends a waiting read")
    void wavMicrophone() throws Exception {
        short[] speech = VoiceFakes.tone(16_000, 300, 0.5, 1_600);
        Path wav = temp.resolve("mic.wav");
        WavCodec.write(new Pcm(16_000, speech), wav);
        AtomicLong nanos = new AtomicLong();
        MicrophoneCapture.CaptureLine line = DevAudio.wavLines(wav, nanos::get).open(MONO_16K);
        line.start();
        assertEquals(0, line.available(), "nothing is due before any time has passed");
        nanos.addAndGet(50_000_000L);
        assertEquals(1_600, line.available(), "50 ms is 800 samples");
        byte[] buffer = new byte[1_600];
        assertEquals(1_600, line.read(buffer, 0, buffer.length));
        assertArrayEquals(java.util.Arrays.copyOf(speech, 800), MicrophoneCapture.toMono(buffer, MONO_16K));
        nanos.addAndGet(100_000_000L);
        byte[] rest = new byte[3_200];
        assertEquals(3_200, line.read(rest, 0, rest.length));
        short[] heard = MicrophoneCapture.toMono(rest, MONO_16K);
        assertArrayEquals(java.util.Arrays.copyOfRange(speech, 800, 1_600), java.util.Arrays.copyOf(heard, 800));
        assertTrue(java.util.Arrays.stream(java.util.Arrays.copyOfRange(toInts(heard), 800, 1_600))
                .allMatch(sample -> sample == 0), "after the file, silence");
        Thread reader = new Thread(() -> line.read(new byte[1_600], 0, 1_600));
        reader.start();
        Thread.sleep(50);
        assertTrue(reader.isAlive(), "a read waits for its audio to be due");
        line.stop();
        reader.join(2_000);
        assertTrue(!reader.isAlive(), "stopping ends it");
        assertThrows(LineUnavailableException.class, () -> DevAudio.wavLines(wav, nanos::get).open(
                new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 48_000, 16, 2, 4, 48_000, false)));
    }

    @Test
    @DisplayName("the WAV reaches a real capture as the microphone, resampled to what it asked for")
    void throughTheCapture() throws Exception {
        Path wav = temp.resolve("mic.wav");
        WavCodec.write(new Pcm(24_000, VoiceFakes.tone(24_000, 300, 0.5, 4_800)), wav);
        MicrophoneCapture capture = new MicrophoneCapture(DevAudio.wavLines(wav, System::nanoTime));
        assertTrue(capture.start().available());
        Thread.sleep(400);
        Pcm heard = capture.stop();
        assertEquals(16_000, heard.sampleRate());
        assertTrue(heard.durationMillis() >= 200 && heard.peak() > 10_000, heard.toString());
    }

    @Test
    @DisplayName("the tee writes each clip, numbered after any already there, named for what it was")
    void tee() throws Exception {
        Path into = temp.resolve("tee");
        Files.createDirectories(into);
        Files.write(into.resolve("lumen-0007-chime.wav"), new byte[0]);
        AudioPlayer.Tap tap = DevAudio.tee(into);
        Pcm clip = new Pcm(24_000, VoiceFakes.tone(24_000, 440, 0.3, 2_400));
        tap.played("acknowledgement", clip);
        tap.played("speech-3-0", clip);
        try (var files = Files.list(into)) {
            assertEquals(List.of("lumen-0007-chime.wav", "lumen-0008-acknowledgement.wav", "lumen-0009-speech-3-0.wav"),
                    files.map(path -> path.getFileName().toString()).sorted().toList());
        }
        assertEquals(clip, WavCodec.read(into.resolve("lumen-0008-acknowledgement.wav")));
    }

    private static int[] toInts(short[] samples) {
        int[] out = new int[samples.length];
        for (int i = 0; i < samples.length; i++) {
            out[i] = samples[i];
        }
        return out;
    }
}
