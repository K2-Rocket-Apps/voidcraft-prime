package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeProcess;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SherpaMoonshineRecognizerTest {

    /** The line sherpa-onnx-offline 2.0.0 printed on standard output for a Kokoro clip, 2026-10-24, shortened. */
    private static final String RESULT = "{\"lang\": \"\", \"emotion\": \"\", \"event\": \"\","
            + " \"text\": \"Warning shield"
            + " strength at 40%. The Porta Mitter is not receiving power.\", \"timestamps\": [], \"durations\": [],"
            + " \"tokens\":[\" Warning\", \" shield\", \"%.\"], \"ys_log_probs\": [], \"words\": []}\n";
    private static final String SILENT = "{\"lang\": \"\", \"emotion\": \"\", \"event\": \"\", \"text\": \"\","
            + " \"timestamps\": [], \"durations\": [], \"tokens\":[], \"ys_log_probs\": [], \"words\": []}\n";

    @TempDir
    Path temp;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("the recording goes to a temporary WAV, the command names every Moonshine file, and the file goes")
    void commandAndTranscript() throws Exception {
        Pcm speech = speech();
        AtomicReference<Pcm> heard = new AtomicReference<>();
        FakeRunner runner = new FakeRunner(spec -> {
            heard.set(read(Path.of(spec.command().get(spec.command().size() - 1))));
            return FakeProcess.exited(0, RESULT, "Creating recognizer ...\nDone!\n");
        });
        String text = recognizer(runner, 5_000).transcribe(speech, CancelToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals("Warning shield strength at 40%. The Porta Mitter is not receiving power.", text);
        ProcessRunner.Spec spec = runner.started.get(0);
        List<String> command = spec.command();
        Path wav = Path.of(command.get(command.size() - 1));
        assertEquals(List.of(Path.of("/opt/sherpa/bin/sherpa-onnx-offline").toString(), "--print-args=false",
                "--moonshine-preprocessor=" + Path.of("/models/moonshine/preprocess.onnx"),
                "--moonshine-encoder=" + Path.of("/models/moonshine/encode.int8.onnx"),
                "--moonshine-uncached-decoder=" + Path.of("/models/moonshine/uncached_decode.int8.onnx"),
                "--moonshine-cached-decoder=" + Path.of("/models/moonshine/cached_decode.int8.onnx"),
                "--tokens=" + Path.of("/models/moonshine/tokens.txt"), "--num-threads=2", "--", wav.toString()),
                command);
        assertEquals(temp, wav.getParent(), "the recording is written where the configuration says");
        assertEquals(speech, heard.get(), "the process was given exactly the recording");
        assertEquals(Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib"), spec.environment());
        assertTrue(spec.stdin().isEmpty());
        assertFalse(Files.exists(wav), "the recording is deleted once the process ends");
    }

    @Test
    @DisplayName("silence, a tap of the key and an empty recording are answered empty without starting a process")
    void silenceSkipsTheProcess() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(0, RESULT, ""));
        SherpaMoonshineRecognizer recognizer = recognizer(runner, 5_000);
        assertEquals("", recognizer.transcribe(new Pcm(16_000, new short[16_000]), CancelToken.NONE).get());
        short[] faint = VoiceFakes.tone(16_000, 300, 0.001, 16_000);
        assertEquals("", recognizer.transcribe(new Pcm(16_000, faint), CancelToken.NONE).get());
        Pcm tap = new Pcm(16_000, VoiceFakes.tone(16_000, 300, 0.5, 800));
        assertEquals("", recognizer.transcribe(tap, CancelToken.NONE).get(), "50 ms is a tap, not speech");
        assertEquals("", recognizer.transcribe(Pcm.empty(16_000), CancelToken.NONE).get());
        assertTrue(runner.started.isEmpty());
    }

    @Test
    @DisplayName("speech Moonshine hears nothing in comes back as its empty text")
    void emptyResult() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(0, SILENT, ""));
        assertEquals("", recognizer(runner, 5_000).transcribe(speech(), CancelToken.NONE).get(5, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("output that is not one JSON result with a text is refused by name")
    void malformedOutput() {
        assertTranscriptRefused("Done!\n", "printed no result");
        assertTranscriptRefused("{\"text\": \"unterminated\n", "not JSON");
        assertTranscriptRefused("{\"lang\": \"\"}\n", "has no text");
        assertTranscriptRefused("{\"text\": 5}\n", "has no text");
    }

    @Test
    @DisplayName("the last JSON line is the result, whatever is printed before it")
    void lastJsonLine() throws IOException {
        assertEquals("second", SherpaMoonshineRecognizer.transcript("noise\n{\"text\": \"first\"}\n"
                + "{\"text\": \" second \"}\n\n"));
    }

    @Test
    @DisplayName("a failing process is reported with its exit code and the end of its error output")
    void failingProcess() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(1, "",
                "line one\nline two\n/csrc/file.cc:Load:42 tokens.txt does not exist\n"));
        IOException failure = failure(recognizer(runner, 5_000).transcribe(speech(), CancelToken.NONE));
        assertTrue(failure.getMessage().contains("exited 1"), failure.getMessage());
        assertTrue(failure.getMessage().contains("tokens.txt does not exist"), failure.getMessage());
        assertTempEmpty();
    }

    @Test
    @DisplayName("cancelling stops the process at once and the recording is still deleted")
    void cancelStopsTheProcess() throws Exception {
        FakeProcess process = FakeProcess.hanging();
        FakeRunner runner = new FakeRunner(spec -> process);
        CancelToken cancel = new CancelToken();
        CompletableFuture<String> transcript = recognizer(runner, 60_000).transcribe(speech(), cancel);
        assertTrue(process.waiting.await(5, TimeUnit.SECONDS), "the worker is waiting on the process");
        cancel.cancel();
        ExecutionException failed = assertThrows(ExecutionException.class, () -> transcript.get(5, TimeUnit.SECONDS));
        assertInstanceOf(CancelToken.CancelledException.class, failed.getCause());
        assertTrue(process.stops.get() >= 1, "the process was stopped");
        assertTempEmpty();
    }

    @Test
    @DisplayName("a process still running at the deadline is stopped and reported as timed out")
    void timeout() throws Exception {
        FakeProcess process = FakeProcess.hanging();
        IOException failure = failure(recognizer(new FakeRunner(spec -> process), 200)
                .transcribe(speech(), CancelToken.NONE));
        assertTrue(failure.getMessage().contains("did not finish within 200 ms"), failure.getMessage());
        assertTrue(process.stops.get() >= 1);
        assertTempEmpty();
    }

    @Test
    @DisplayName("a program that cannot be started fails the transcript, and nothing is left behind")
    void cannotStart() throws Exception {
        IOException failure = failure(recognizer(new FakeRunner(spec -> null), 5_000)
                .transcribe(speech(), CancelToken.NONE));
        assertEquals("no such program", failure.getMessage());
        assertTempEmpty();
    }

    @Test
    @DisplayName("a recording longer than a minute is refused before anything runs")
    void tooLong() {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(0, RESULT, ""));
        Pcm long1 = new Pcm(16_000, VoiceFakes.tone(16_000, 300, 0.5, 16_000 * 61));
        ExecutionException failed = assertThrows(ExecutionException.class,
                () -> recognizer(runner, 5_000).transcribe(long1, CancelToken.NONE).get());
        assertInstanceOf(IllegalArgumentException.class, failed.getCause());
        assertTrue(runner.started.isEmpty());
    }

    private SherpaMoonshineRecognizer recognizer(FakeRunner runner, long timeoutMillis) {
        SherpaMoonshineRecognizer.Config config = new SherpaMoonshineRecognizer.Config(
                Path.of("/opt/sherpa/bin/sherpa-onnx-offline"), Path.of("/models/moonshine"), temp, 2, timeoutMillis,
                Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib"));
        return new SherpaMoonshineRecognizer(config, runner, executor);
    }

    private static Pcm speech() {
        return new Pcm(16_000, VoiceFakes.tone(16_000, 220, 0.3, 16_000));
    }

    private static Pcm read(Path wav) {
        try {
            return WavCodec.read(wav);
        } catch (IOException e) {
            throw new AssertionError("the recognizer was not given a readable WAV", e);
        }
    }

    private static IOException failure(CompletableFuture<?> future) {
        ExecutionException failed = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        return assertInstanceOf(IOException.class, failed.getCause());
    }

    private static void assertTranscriptRefused(String stdout, String reason) {
        IOException refused = assertThrows(IOException.class, () -> SherpaMoonshineRecognizer.transcript(stdout));
        assertTrue(refused.getMessage().contains(reason), refused.getMessage());
    }

    private void assertTempEmpty() throws IOException {
        try (Stream<Path> files = Files.list(temp)) {
            assertEquals(List.of(), files.toList(), "no temporary file is left");
        }
    }
}
