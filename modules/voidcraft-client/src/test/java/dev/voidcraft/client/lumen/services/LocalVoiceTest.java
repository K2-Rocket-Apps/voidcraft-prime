package dev.voidcraft.client.lumen.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.voice.AudioPlayer;
import dev.voidcraft.client.lumen.voice.Chime;
import dev.voidcraft.client.lumen.voice.MicrophoneCapture;
import dev.voidcraft.client.lumen.voice.Pcm;
import dev.voidcraft.client.lumen.voice.VoiceProblem;
import dev.voidcraft.client.lumen.voice.WakeWordListener;
import dev.voidcraft.client.lumen.voice.WavCodec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.AudioFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #526: the voice checks its runtime before first use, fails with a readable cause, reports a preview played only
 * once it reached the speaker, and plays the chime as a cue the wake word does not hear.
 */
class LocalVoiceTest {

    private static final String OWN = "sherpa-onnx version : 2.0.0\nonnxruntime version : 1.28.2\n";
    private static final String SYSTEM32 = "sherpa-onnx version : 2.0.0\nonnxruntime version : 1.17.1\n";

    @TempDir
    Path root;

    private final AtomicLong clock = new AtomicLong(1_000_000);
    private final AtomicInteger prepared = new AtomicInteger();
    private final Programs programs = new Programs();
    private final Speakers speakers = new Speakers();
    private final Problems problems = new Problems();
    private volatile short[] microphone = new short[0];
    private volatile CountDownLatch preparing;
    private LocalVoice voice;

    @AfterEach
    void shutdown() {
        if (voice != null) {
            voice.shutdown();
        }
    }

    private LocalVoice voice() throws IOException {
        Path bin = Files.createDirectories(root.resolve("bin"));
        for (String program : List.of("sherpa-onnx-offline", "sherpa-onnx-offline-tts", "sherpa-onnx-keyword-spotter",
                "sherpa-onnx-version")) {
            Files.write(bin.resolve(program), new byte[0]);
        }
        Path kokoro = Files.createDirectories(root.resolve("kokoro"));
        Files.write(kokoro.resolve("model.onnx"), new byte[1]);
        Path moonshine = Files.createDirectories(root.resolve("moonshine"));
        Files.write(moonshine.resolve("tokens.txt"), new byte[1]);
        LocalVoice.Paths paths = new LocalVoice.Paths(bin.resolve("sherpa-onnx-offline"),
                bin.resolve("sherpa-onnx-offline-tts"), bin.resolve("sherpa-onnx-keyword-spotter"),
                bin.resolve("sherpa-onnx-version"), bin, kokoro, moonshine, root.resolve("kws"), root.resolve("cache"),
                () -> {
                    CountDownLatch wait = preparing;
                    try {
                        if (wait != null && !wait.await(10, TimeUnit.SECONDS)) {
                            throw new IOException("the test never let the preparation go on");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted", interrupted);
                    }
                    prepared.incrementAndGet();
                    return "copied onnxruntime.dll beside the programs";
                });
        voice = new LocalVoice(paths, programs, format -> new MicrophoneLine(microphone), speakers, clock::get);
        voice.useWakeEvents(problems);
        return voice;
    }

    @Test
    @DisplayName("the check prepares the runtime, runs the version program, then speaks one real line, once a session")
    void healthy() throws Exception {
        voice();
        assertEquals(LumenServices.Voice.Health.State.UNCHECKED, voice.health().state());
        LumenServices.Voice.Health health = voice.checkHealth(false).get(10, TimeUnit.SECONDS);
        assertTrue(health.ready(), health.detail());
        assertEquals("2.0.0", health.sherpaOnnx());
        assertEquals("1.28.2", health.onnxRuntime());
        assertEquals(1, prepared.get());
        assertEquals(List.of("sherpa-onnx-version", "sherpa-onnx-offline-tts"), programs.names());
        assertTrue(health.detail().contains("copied onnxruntime.dll"), health.detail());
        assertTrue(health.detail().contains("Kokoro"), health.detail());
        assertTrue(programs.spoken.get(0).equals("Yes?"), "the test line is the acknowledgement: " + programs.spoken);
        assertTrue(voice.checkHealth(false).get(10, TimeUnit.SECONDS).ready());
        assertEquals(2, programs.started.size(), "checked once a session");
        voice.checkHealth(true).get(10, TimeUnit.SECONDS);
        assertEquals(2, prepared.get(), "unless asked again");
    }

    @Test
    @DisplayName("System32's onnxruntime fails the check by name, and every use then fails with it, reported once")
    void incompatibleRuntime() throws Exception {
        programs.version = SYSTEM32;
        voice();
        LumenServices.Voice.Health health = voice.checkHealth(false).get(10, TimeUnit.SECONDS);
        assertEquals(LumenServices.Voice.Health.State.FAILED, health.state());
        assertEquals("The speech runtime is unavailable: Windows loaded an incompatible onnxruntime.dll.",
                health.headline());
        assertEquals("1.17.1", health.onnxRuntime());
        assertEquals(List.of("sherpa-onnx-version"), programs.names(), "nothing else was run against it");

        LumenSettings.Voice settings = LumenSettings.Voice.DEFAULTS.withSpeak(true);
        LumenServices.Voice.Spoken first = voice.speak("Shields are up.", settings).get(10, TimeUnit.SECONDS);
        assertEquals(LumenServices.Voice.Spoken.Outcome.FAILED, first.outcome());
        assertEquals("Spoken replies are unavailable: Windows loaded an incompatible onnxruntime.dll.",
                first.headline());
        voice.speak("Hull at 60 percent.", settings).get(10, TimeUnit.SECONDS);
        assertEquals(1, problems.headlines.size(), "the same failure is reported once: " + problems.headlines);
        assertEquals(first.headline(), problems.headlines.get(0));
        assertTrue(problems.details.get(0).stream().anyMatch(line -> line.contains("1.17.1")));

        microphone = tone(16_000, 16_000);
        voice.startListening();
        ExecutionException refused = assertThrows(ExecutionException.class, () -> voice.stopListening()
                .get(10, TimeUnit.SECONDS));
        assertEquals("Voice recognition is unavailable: Windows loaded an incompatible onnxruntime.dll.",
                VoiceProblem.of(VoiceProblem.Stage.RECOGNITION, refused).orElseThrow().headline(),
                "push-to-talk keeps the cause");
        assertEquals(List.of("sherpa-onnx-version"), programs.names(), "no recognizer was started against it");
    }

    @Test
    @DisplayName("a preview is played only once its sound has reached the speaker, whether replies are on or not")
    void previewPlays() throws Exception {
        voice();
        speakers.gate = new CountDownLatch(1);
        var preview = voice.preview(LumenSettings.Voice.DEFAULTS.withVolume(0.5));
        speakers.firstWrite.await(10, TimeUnit.SECONDS);
        assertFalse(preview.isDone(), "not reported while its sound is still on its way to the speaker");
        speakers.gate.countDown();
        LumenServices.Voice.Spoken spoken = preview.get(10, TimeUnit.SECONDS);
        assertTrue(spoken.played(), spoken.toString());
        assertTrue(speakers.written.size() > 0);
        assertTrue(programs.spoken.contains("This is Lumen."), programs.spoken.toString());
    }

    @Test
    @DisplayName("a preview whose synthesizer fails says why, with the program's own words")
    void previewFails() throws Exception {
        programs.speechExit = 0xC0000005;
        voice();
        LumenServices.Voice.Spoken spoken = voice.preview(LumenSettings.Voice.DEFAULTS).get(10, TimeUnit.SECONDS);
        assertEquals(LumenServices.Voice.Spoken.Outcome.FAILED, spoken.outcome());
        assertEquals("Spoken replies are unavailable: the speech runtime crashed.", spoken.headline(),
                "the check's own synthesis failed first, and the preview says so");
        assertEquals(LumenServices.Voice.Health.State.FAILED, voice.health().state());
        assertTrue(spoken.detail().contains("Kokoro failed"), spoken.detail());
    }

    @Test
    @DisplayName("push-to-talk held 1.5 s or more over digital silence says the microphone gives nothing")
    void silentMicrophone() throws Exception {
        voice();
        microphone = new short[32_000];
        voice.startListening();
        ExecutionException silent = assertThrows(ExecutionException.class, () -> voice.stopListening()
                .get(10, TimeUnit.SECONDS));
        assertInstanceOf(VoiceProblem.SilentMicrophoneException.class, silent.getCause());
        assertEquals(VoiceProblem.Stage.MICROPHONE, VoiceProblem.of(VoiceProblem.Stage.RECOGNITION, silent)
                .orElseThrow().stage());
        microphone = tone(16_000, 16_000);
        voice.startListening();
        assertEquals("raise shields", voice.stopListening().get(10, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("no false alarm: a short silent press, or a quiet room heard by a working microphone, is just silence")
    void quietIsNotSilent() throws Exception {
        voice();
        microphone = new short[16_000];
        voice.startListening();
        assertEquals("", voice.stopListening().get(10, TimeUnit.SECONDS), "a second's press is \"heard nothing\"");
        short[] room = new short[48_000];
        java.util.Random noise = new java.util.Random(526);
        for (int i = 0; i < room.length; i++) {
            room[i] = (short) (noise.nextGaussian() * 10);
        }
        microphone = room;
        voice.startListening();
        assertEquals("", voice.stopListening().get(10, TimeUnit.SECONDS),
                "three seconds of a quiet room's own noise is a working microphone hearing no words");
    }

    @Test
    @DisplayName("the chime plays at the voice volume as a cue the wake word does not hear, and not when it is off")
    void chime() throws Exception {
        voice();
        LumenSettings.Voice settings = LumenSettings.Voice.DEFAULTS.withVolume(0.5);
        voice.chime(settings.withChime(false));
        assertEquals(0, speakers.written.size());
        voice.chime(settings);
        speakers.awaitDone(Chime.clip().length() * 2);
        assertEquals(WakeWordListener.Cue.CHIME, voice.cue(), "its echo is still dying away");
        short[] heard = speakers.samples();
        assertEquals(Chime.clip().length(), heard.length);
        assertEquals(Math.round(Chime.clip().peak() * 0.5), peak(heard), 1);
        clock.addAndGet(LocalVoice.CUE_TAIL_MILLIS + 1);
        assertEquals(WakeWordListener.Cue.NONE, voice.cue());
    }

    @Test
    @DisplayName("a speed dragged through thirty values makes one acknowledgement, for the last, once it stands still")
    void acknowledgementWaitsForTheSettings() throws Exception {
        voice();
        LumenSettings.Voice wake = LumenSettings.Voice.DEFAULTS.withWakeWord(true);
        voice.useSettings(LumenSettings.DEFAULTS.withVoice(wake));
        assertTrue(voice.checkHealth(false).get(10, TimeUnit.SECONDS).ready());
        assertEquals(List.of("Yes?"), programs.spoken, "the check's own line, kept as the acknowledgement");
        LumenSettings.Voice last = wake;
        for (int step = 1; step <= 30; step++) {
            clock.addAndGet(50);
            last = wake.withSpeed(1.0 + step * 0.02);
            voice.useSettings(LumenSettings.DEFAULTS.withVoice(last));
        }
        clock.addAndGet(LocalVoice.ACKNOWLEDGEMENT_SETTLE_MILLIS - 50);
        voice.wake(false, false);
        Thread.sleep(200);
        assertEquals(1, programs.spoken.size(), "nothing is made while the settings keep changing");
        clock.addAndGet(50);
        voice.wake(false, false);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (programs.spoken.size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        voice.useSettings(LumenSettings.DEFAULTS.withVoice(last));
        voice.wake(false, false);
        Thread.sleep(200);
        assertEquals(2, programs.spoken.size(), "one, once they stood still: " + programs.spoken);
        String scale = "--kokoro-length-scale=" + 1.0 / last.speed();
        assertTrue(programs.started.get(programs.started.size() - 1).command().contains(scale),
                "made for the last speed: " + programs.started.get(programs.started.size() - 1).command());
    }

    @Test
    @DisplayName("a check asked for again while one runs is run once more after it, not answered by the stale one")
    void checkAgainWhileChecking() throws Exception {
        voice();
        preparing = new CountDownLatch(1);
        var first = voice.checkHealth(false);
        var again = voice.checkHealth(true);
        assertNotSame(first, again);
        assertSame(again, voice.checkHealth(true), "every request while it runs shares the one more check");
        assertSame(first, voice.checkHealth(false), "one that does not ask again is answered by the running check");
        preparing.countDown();
        assertTrue(first.get(10, TimeUnit.SECONDS).ready());
        assertTrue(again.get(10, TimeUnit.SECONDS).ready());
        assertEquals(2, prepared.get(), "the second check ran, after the first had ended");
        assertEquals(List.of("sherpa-onnx-version", "sherpa-onnx-offline-tts", "sherpa-onnx-version",
                "sherpa-onnx-offline-tts"), programs.names());
    }

    @Test
    @DisplayName("Lumen answers its name with \"Yes?\", or with the persona's form of address")
    void acknowledgementText() {
        assertEquals("Yes?", LocalVoice.acknowledgementText(""));
        assertEquals("Yes, Captain?", LocalVoice.acknowledgementText(" Captain "));
    }

    private static short[] tone(int rate, int samples) {
        short[] out = new short[samples * rate / 16_000];
        for (int i = 0; i < out.length; i++) {
            out[i] = (short) (8_000 * Math.sin(2 * Math.PI * 300 * i / rate));
        }
        return out;
    }

    private static int peak(short[] samples) {
        int peak = 0;
        for (short sample : samples) {
            peak = Math.max(peak, Math.abs(sample));
        }
        return peak;
    }

    /** The four sherpa-onnx programs, played by the test: each answers at once as the real one would. */
    private static final class Programs implements ProcessRunner {

        final List<Spec> started = new CopyOnWriteArrayList<>();
        final List<String> spoken = new CopyOnWriteArrayList<>();
        volatile String version = OWN;
        volatile int speechExit;

        List<String> names() {
            return started.stream().map(spec -> Path.of(spec.command().get(0)).getFileName().toString()).toList();
        }

        @Override
        public Running start(Spec spec) throws IOException {
            started.add(spec);
            String name = Path.of(spec.command().get(0)).getFileName().toString();
            return switch (name) {
                case "sherpa-onnx-version" -> new Exited(0, version, "");
                case "sherpa-onnx-offline-tts" -> {
                    spoken.add(spec.command().get(spec.command().size() - 1));
                    if (speechExit != 0) {
                        yield new Exited(speechExit, "", "Kokoro failed to load its model\n");
                    }
                    String output = spec.command().stream().filter(arg -> arg.startsWith("--output-filename="))
                            .findFirst().orElseThrow().substring("--output-filename=".length());
                    WavCodec.write(new Pcm(24_000, tone(24_000, 4_000)), Path.of(output));
                    yield new Exited(0, "", "");
                }
                case "sherpa-onnx-offline" -> new Exited(0, "{\"text\": \"raise shields\"}\n", "");
                default -> throw new IOException("no such program: " + name);
            };
        }
    }

    /** A process that has already ended. */
    private record Exited(int code, String out, String err) implements ProcessRunner.Running {

        @Override
        public boolean alive() {
            return false;
        }

        @Override
        public Optional<Integer> waitFor(long timeoutMillis) {
            return Optional.of(code);
        }

        @Override
        public String stdout() {
            return out;
        }

        @Override
        public String stderr() {
            return err;
        }

        @Override
        public void stop() {
        }
    }

    /** Speakers that keep what is written; with a gate, writes wait until it opens. */
    private static final class Speakers implements AudioPlayer.LineFactory {

        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        final CountDownLatch firstWrite = new CountDownLatch(1);
        volatile CountDownLatch gate;

        @Override
        public AudioPlayer.PlaybackLine open(AudioFormat format) {
            return new AudioPlayer.PlaybackLine() {
                private volatile boolean stopped;

                @Override
                public void start() {
                }

                @Override
                public int write(byte[] buffer, int offset, int length) {
                    firstWrite.countDown();
                    CountDownLatch waiting = gate;
                    try {
                        while (waiting != null && !stopped && !waiting.await(5, TimeUnit.MILLISECONDS)) {
                            Thread.onSpinWait();
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return 0;
                    }
                    synchronized (written) {
                        written.write(buffer, offset, length);
                    }
                    return length;
                }

                @Override
                public void drain() {
                }

                @Override
                public void stop() {
                    stopped = true;
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            };
        }

        void awaitDone(int samples) throws InterruptedException {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (written.size() < samples && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            Thread.sleep(50);
        }

        short[] samples() {
            byte[] bytes;
            synchronized (written) {
                bytes = written.toByteArray();
            }
            short[] out = new short[bytes.length / 2];
            for (int i = 0; i < out.length; i++) {
                out[i] = (short) ((bytes[2 * i + 1] << 8) | (bytes[2 * i] & 0xff));
            }
            return out;
        }
    }

    /** A microphone that delivers one recording, then nothing. */
    private static final class MicrophoneLine implements MicrophoneCapture.CaptureLine {

        private final byte[] audio;
        private int at;
        private volatile boolean stopped;

        MicrophoneLine(short[] samples) {
            audio = new byte[samples.length * 2];
            for (int i = 0; i < samples.length; i++) {
                audio[2 * i] = (byte) samples[i];
                audio[2 * i + 1] = (byte) (samples[i] >> 8);
            }
        }

        @Override
        public void start() {
        }

        @Override
        public synchronized int read(byte[] buffer, int offset, int length) {
            int take = Math.min(length, audio.length - at);
            if (take <= 0) {
                try {
                    while (!stopped) {
                        wait(5);
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return 0;
            }
            System.arraycopy(audio, at, buffer, offset, take);
            at += take;
            return take;
        }

        @Override
        public synchronized int available() {
            return audio.length - at;
        }

        @Override
        public void stop() {
            stopped = true;
        }

        @Override
        public void close() {
            stopped = true;
        }
    }

    /** What the conversation would be told. */
    private static final class Problems implements LumenServices.Voice.WakeEvents {

        final List<String> headlines = new CopyOnWriteArrayList<>();
        final List<List<String>> details = new CopyOnWriteArrayList<>();

        @Override
        public void listening() {
        }

        @Override
        public void woke() {
        }

        @Override
        public void awaiting() {
        }

        @Override
        public void order(String text) {
        }

        @Override
        public void notice(String text) {
        }

        @Override
        public void problem(String headline, List<String> detail) {
            headlines.add(headline);
            details.add(detail);
        }
    }
}
