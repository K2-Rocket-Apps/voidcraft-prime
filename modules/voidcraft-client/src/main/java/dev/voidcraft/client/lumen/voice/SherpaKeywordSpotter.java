package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * Spots the wake word with the k2-fsa English keyword-spotting zipformer run by sherpa-onnx 2.0.0's
 * {@code sherpa-onnx-keyword-spotter}, a separate process (Issue #522, ADR-0138), exactly as Moonshine and Kokoro run
 * (ADR-0136 D10, D11).
 *
 * <p><b>One process a clip.</b> The program reads WAV files and exits. 2.0.0 has no program that reads a stream from
 * its input; its microphone variant opens the device itself through PortAudio, outside Java's control (ADR-0138
 * says why that was not used). A run costs about one second of one core, almost all of it the model's load (measured
 * 2026-10-24: 1.0 s wall, 52 MiB peak, 0.1 s of it decoding 1.3 s of audio), so it is run only on an utterance the
 * {@link UtteranceDetector} cut from the stream, never on silence.
 *
 * <p>The clip is written to a temporary WAV, with {@value #PAD_MILLIS} ms of silence after it so a wake word at the
 * clip's very end still has the trailing blank the spotter waits for, and deleted when the process ends however it
 * ends. The keyword file, {@link WakeWord#KEYWORD_LINE}, is written beside it once. The program prints one JSON object
 * for each detection on standard output (checked 2026-10-24) and nothing for a clip without one.
 */
public final class SherpaKeywordSpotter implements KeywordSpotter {

    /** Silence appended to every clip. */
    public static final long PAD_MILLIS = 300;

    /** How long one run may take, model load included, before it is stopped. */
    public static final long DEFAULT_TIMEOUT_MILLIS = 15_000;

    /** The longest clip accepted; the detector cuts utterances well before it. */
    public static final long MAX_CLIP_MILLIS = 15_000;

    /** The keyword file's name in the temporary directory. */
    static final String KEYWORDS_FILE = "lumen-wake-keywords.txt";

    private static final JsonParser.Limits RESULT_LIMITS = new JsonParser.Limits(65_536, 4, 32, 4_096, 16_384, 64);

    /**
     * Where the spotter and its model are.
     *
     * @param executable {@code sherpa-onnx-keyword-spotter}
     * @param modelDirectory the KWS model's directory
     * @param tempDirectory where clips and the keyword file are written for the process to read
     * @param threads {@code --num-threads}, 1 to 4
     * @param timeoutMillis how long one run may take
     * @param environment what the process needs set, such as its library path
     */
    public record Config(Path executable, Path modelDirectory, Path tempDirectory, int threads, long timeoutMillis,
            Map<String, String> environment) {

        public Config {
            Objects.requireNonNull(executable, "executable");
            Objects.requireNonNull(modelDirectory, "modelDirectory");
            Objects.requireNonNull(tempDirectory, "tempDirectory");
            environment = Map.copyOf(environment);
            if (threads < 1 || threads > 4) {
                throw new IllegalArgumentException("threads " + threads + " is outside 1 to 4");
            }
            if (timeoutMillis <= 0) {
                throw new IllegalArgumentException("a run needs a positive timeout");
            }
        }

        /**
         * The usual configuration: one thread (the model is tiny and its load is single-threaded),
         * {@value #DEFAULT_TIMEOUT_MILLIS} ms, and the library path pointed at sherpa-onnx's {@code lib} directory.
         *
         * @param executable {@code sherpa-onnx-keyword-spotter}
         * @param libraryDirectory the directory holding {@code libonnxruntime}
         * @param modelDirectory the KWS model's directory
         * @param tempDirectory where clips are written
         * @return the configuration
         */
        public static Config of(Path executable, Path libraryDirectory, Path modelDirectory, Path tempDirectory) {
            return new Config(executable, modelDirectory, tempDirectory, 1, DEFAULT_TIMEOUT_MILLIS,
                    SherpaProcess.libraryEnvironment(libraryDirectory));
        }
    }

    private final Config config;
    private final ProcessRunner runner;
    private final Executor executor;

    /**
     * @param config where the spotter is
     * @param runner what starts its process
     * @param executor where the wait for the process runs; never the game's render thread
     */
    public SherpaKeywordSpotter(Config config, ProcessRunner runner, Executor executor) {
        this.config = Objects.requireNonNull(config, "config");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    @Override
    public CompletableFuture<Boolean> spot(Pcm pcm, CancelToken cancel) {
        Objects.requireNonNull(pcm, "pcm");
        Objects.requireNonNull(cancel, "cancel");
        if (pcm.durationMillis() > MAX_CLIP_MILLIS) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("a clip of " + pcm.durationMillis()
                    + " ms is longer than the " + MAX_CLIP_MILLIS + " ms accepted"));
        }
        if (pcm.durationMillis() < SherpaMoonshineRecognizer.MIN_SPEECH_MILLIS
                || pcm.peak() < SherpaMoonshineRecognizer.SILENCE_PEAK) {
            return CompletableFuture.completedFuture(false);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return run(pcm, cancel);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, executor).handle((heard, error) -> {
            if (error == null) {
                return heard;
            }
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause()
                    : error;
            throw new CompletionException(cause instanceof UncheckedIOException ? cause.getCause() : cause);
        });
    }

    private boolean run(Pcm pcm, CancelToken cancel) throws IOException {
        cancel.check();
        Path keywords = keywordsFile();
        Path wav = Files.createTempFile(config.tempDirectory(), "lumen-kws-", ".wav");
        try {
            WavCodec.write(padded(pcm), wav);
            SherpaProcess.Finished finished = SherpaProcess.run(runner, spec(keywords, wav), cancel,
                    config.timeoutMillis(), "the wake-word spotter");
            if (finished.exitCode() != 0) {
                throw new IOException("the wake-word spotter exited " + finished.exitCode() + ": "
                        + SherpaProcess.tail(finished.stderr()));
            }
            return heard(finished.stdout());
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    /** Writes the keyword file when it is missing or holds anything else. */
    Path keywordsFile() throws IOException {
        Path file = config.tempDirectory().resolve(KEYWORDS_FILE);
        byte[] wanted = (WakeWord.KEYWORD_LINE + "\n").getBytes(StandardCharsets.UTF_8);
        if (!Files.isRegularFile(file) || !java.util.Arrays.equals(Files.readAllBytes(file), wanted)) {
            Files.createDirectories(config.tempDirectory());
            Path written = Files.createTempFile(config.tempDirectory(), "lumen-kws-keywords-", ".txt");
            try {
                Files.write(written, wanted);
                Files.move(written, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(written);
            }
        }
        return file;
    }

    /** @return the clip with {@value #PAD_MILLIS} ms of silence after it */
    static Pcm padded(Pcm pcm) {
        short[] samples = pcm.array();
        short[] out = java.util.Arrays.copyOf(samples, samples.length + (int) (pcm.sampleRate() * PAD_MILLIS / 1000));
        return Pcm.wrap(pcm.sampleRate(), out);
    }

    /**
     * The process to start for one clip.
     *
     * @param keywords the keyword file
     * @param wav the clip
     * @return the specification
     */
    ProcessRunner.Spec spec(Path keywords, Path wav) {
        return new ProcessRunner.Spec(command(keywords, wav), config.tempDirectory(), config.environment(),
                Optional.empty());
    }

    /**
     * The command line, one argument an element, the clip last after {@code --}.
     *
     * @param keywords the keyword file
     * @param wav the clip
     * @return the command
     */
    List<String> command(Path keywords, Path wav) {
        Path model = config.modelDirectory();
        return List.of(
                config.executable().toString(),
                "--print-args=false",
                "--tokens=" + model.resolve("tokens.txt"),
                "--encoder=" + model.resolve("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
                "--decoder=" + model.resolve("decoder-epoch-12-avg-2-chunk-16-left-64.onnx"),
                "--joiner=" + model.resolve("joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
                "--num-threads=" + config.threads(),
                "--keywords-file=" + keywords,
                "--",
                wav.toString());
    }

    /**
     * Reads the program's standard output: whether any line is a JSON object whose {@code keyword} is
     * {@link WakeWord#KEYWORD_LABEL}.
     *
     * @param stdout what it printed
     * @return whether the wake word was heard
     * @throws IOException when a line that looks like a result is not JSON
     */
    static boolean heard(String stdout) throws IOException {
        for (String raw : stdout.split("\n")) {
            String line = raw.strip();
            if (!line.startsWith("{")) {
                continue;
            }
            JsonValue.Obj result;
            try {
                result = JsonParser.parseObject(line, RESULT_LIMITS);
            } catch (JsonParser.JsonFormatException e) {
                throw new IOException("the wake-word spotter printed a result that is not JSON: " + e.getMessage(), e);
            }
            if (result.string("keyword").filter(WakeWord.KEYWORD_LABEL::equals).isPresent()) {
                return true;
            }
        }
        return false;
    }
}
