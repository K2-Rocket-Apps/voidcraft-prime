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
import java.nio.charset.StandardCharsets;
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

class SherpaKeywordSpotterTest {

    /** What sherpa-onnx-keyword-spotter 2.0.0 printed for a Kokoro "Lumen, raise shields." clip, 2026-10-24. */
    private static final String DETECTION = "{\"start_time\":0.00, \"keyword\": \"LUMEN\", \"timestamps\": [0.24,"
            + " 0.28, 0.40, 0.44], \"tokens\":[\" \", \"LU\", \"M\", \"EN\"]}\n";

    @TempDir
    Path temp;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("the clip goes to a padded temporary WAV, the command names the model, and the WAV is deleted")
    void commandAndDetection() throws Exception {
        Pcm clip = speech();
        AtomicReference<Pcm> heard = new AtomicReference<>();
        AtomicReference<String> keywords = new AtomicReference<>();
        FakeRunner runner = new FakeRunner(spec -> {
            heard.set(read(Path.of(spec.command().get(spec.command().size() - 1))));
            keywords.set(readText(Path.of(spec.command().get(spec.command().size() - 3)
                    .substring("--keywords-file=".length()))));
            return FakeProcess.exited(0, DETECTION, "Number of threads: 1\nRTF = 0.076\n");
        });
        assertTrue(spotter(runner, 5_000).spot(clip, CancelToken.NONE).get(5, TimeUnit.SECONDS));
        ProcessRunner.Spec spec = runner.started.get(0);
        List<String> command = spec.command();
        Path wav = Path.of(command.get(command.size() - 1));
        Path model = Path.of("/models/kws");
        assertEquals(List.of(Path.of("/opt/sherpa/bin/sherpa-onnx-keyword-spotter").toString(), "--print-args=false",
                "--tokens=" + model.resolve("tokens.txt"),
                "--encoder=" + model.resolve("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
                "--decoder=" + model.resolve("decoder-epoch-12-avg-2-chunk-16-left-64.onnx"),
                "--joiner=" + model.resolve("joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
                "--num-threads=1", "--keywords-file=" + temp.resolve(SherpaKeywordSpotter.KEYWORDS_FILE), "--",
                wav.toString()), command);
        assertEquals(temp, wav.getParent());
        assertEquals(Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib"), spec.environment());
        assertEquals(WakeWord.KEYWORD_LINE + "\n", keywords.get());
        int pad = (int) (16_000 * SherpaKeywordSpotter.PAD_MILLIS / 1000);
        assertEquals(clip.length() + pad, heard.get().length(), "300 ms of silence follow the clip");
        for (int i = 0; i < clip.length(); i++) {
            assertEquals(clip.sample(i), heard.get().sample(i));
        }
        assertEquals(0, heard.get().sample(heard.get().length() - 1));
        assertOnlyKeywordsLeft();
    }

    @Test
    @DisplayName("no detection line, or another keyword's, is no wake word")
    void noDetection() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(0, "\n", "RTF = 0.07\n"));
        assertFalse(spotter(runner, 5_000).spot(speech(), CancelToken.NONE).get(5, TimeUnit.SECONDS));
        assertFalse(SherpaKeywordSpotter.heard("{\"start_time\":0.0, \"keyword\": \"HELLO WORLD\"}"));
        assertTrue(SherpaKeywordSpotter.heard("noise\n" + DETECTION));
        IOException bad = assertThrows(IOException.class, () -> SherpaKeywordSpotter.heard("{\"keyword\": "));
        assertTrue(bad.getMessage().contains("not JSON"), bad.getMessage());
    }

    @Test
    @DisplayName("silence and a clip too short to hold a word are answered at once, without a process")
    void silenceSkipsTheProcess() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(0, DETECTION, ""));
        SherpaKeywordSpotter spotter = spotter(runner, 5_000);
        assertFalse(spotter.spot(new Pcm(16_000, new short[16_000]), CancelToken.NONE).get(5, TimeUnit.SECONDS));
        assertFalse(spotter.spot(new Pcm(16_000, VoiceFakes.tone(16_000, 220, 0.3, 800)), CancelToken.NONE)
                .get(5, TimeUnit.SECONDS));
        assertTrue(runner.started.isEmpty());
        ExecutionException tooLong = assertThrows(ExecutionException.class, () -> spotter.spot(new Pcm(16_000,
                VoiceFakes.tone(16_000, 220, 0.3, 16_000 * 16)), CancelToken.NONE).get());
        assertInstanceOf(IllegalArgumentException.class, tooLong.getCause());
    }

    @Test
    @DisplayName("a failing spotter is reported with its exit code and the end of its error output")
    void failingProcess() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(255, "", "keywords-file: 'x' does not exist\n"));
        ExecutionException failed = assertThrows(ExecutionException.class,
                () -> spotter(runner, 5_000).spot(speech(), CancelToken.NONE).get(5, TimeUnit.SECONDS));
        IOException cause = assertInstanceOf(IOException.class, failed.getCause());
        assertTrue(cause.getMessage().contains("exited 255"), cause.getMessage());
        assertTrue(cause.getMessage().contains("does not exist"), cause.getMessage());
        assertOnlyKeywordsLeft();
    }

    @Test
    @DisplayName("cancelling stops the spotter at once and its clip is still deleted")
    void cancel() throws Exception {
        FakeProcess process = FakeProcess.hanging();
        CancelToken cancel = new CancelToken();
        CompletableFuture<Boolean> heard = spotter(new FakeRunner(spec -> process), 60_000).spot(speech(), cancel);
        assertTrue(process.waiting.await(5, TimeUnit.SECONDS));
        cancel.cancel();
        ExecutionException failed = assertThrows(ExecutionException.class, () -> heard.get(5, TimeUnit.SECONDS));
        assertInstanceOf(CancelToken.CancelledException.class, failed.getCause());
        assertTrue(process.stops.get() >= 1);
        assertOnlyKeywordsLeft();
    }

    @Test
    @DisplayName("a keyword file someone changed is written back")
    void keywordFileRewritten() throws Exception {
        Files.writeString(temp.resolve(SherpaKeywordSpotter.KEYWORDS_FILE), "▁HE LL O @HELLO\n");
        SherpaKeywordSpotter spotter = spotter(new FakeRunner(spec -> FakeProcess.exited(0, "", "")), 5_000);
        assertEquals(WakeWord.KEYWORD_LINE + "\n", readText(spotter.keywordsFile()));
    }

    private SherpaKeywordSpotter spotter(FakeRunner runner, long timeoutMillis) {
        return new SherpaKeywordSpotter(new SherpaKeywordSpotter.Config(
                Path.of("/opt/sherpa/bin/sherpa-onnx-keyword-spotter"), Path.of("/models/kws"), temp, 1,
                timeoutMillis, Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib")), runner, executor);
    }

    private void assertOnlyKeywordsLeft() throws IOException {
        try (Stream<Path> left = Files.list(temp)) {
            assertEquals(List.of(temp.resolve(SherpaKeywordSpotter.KEYWORDS_FILE)), left.toList(),
                    "only the keyword file outlives a run");
        }
    }

    private static Pcm speech() {
        return new Pcm(16_000, VoiceFakes.tone(16_000, 220, 0.3, 24_000));
    }

    private static Pcm read(Path wav) {
        try {
            return WavCodec.read(wav);
        } catch (IOException e) {
            throw new AssertionError("the spotter was not given a readable WAV", e);
        }
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
