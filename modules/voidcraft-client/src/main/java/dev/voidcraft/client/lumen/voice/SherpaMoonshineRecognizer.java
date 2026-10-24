package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.io.UncheckedIOException;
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
 * Recognizes speech with Moonshine base (English, int8) run by sherpa-onnx 2.0.0's {@code sherpa-onnx-offline}, a
 * separate process (ADR-0136 D10, D11).
 *
 * <p>The recording is written to a temporary WAV, which {@link Files#createTempFile} makes readable by the player alone
 * on a POSIX system, and deleted when the process ends however it ends. The program prints one JSON object a file on
 * standard output and its progress on standard error (checked 2026-10-24), so the transcript is the {@code text} of
 * the last JSON line, parsed strictly; silence comes back as {@code "text": ""}.
 *
 * <p>A recording that is empty, shorter than {@value #MIN_SPEECH_MILLIS} ms or never louder than
 * {@value #SILENCE_PEAK} (about -54 dBFS) is answered empty at once rather than paying the recognizer's second or so
 * of model load to hear nothing; a push-to-talk key tapped by accident is the usual source.
 */
public final class SherpaMoonshineRecognizer implements SpeechRecognizer {

    /** The shortest recording worth recognizing. */
    public static final long MIN_SPEECH_MILLIS = 100;

    /** The peak below which a recording is silence. */
    public static final int SILENCE_PEAK = 64;

    /** The longest recording accepted: the capture's own 30-second limit, with room to spare. */
    public static final long MAX_SPEECH_MILLIS = 60_000;

    /** How long one recognition may take, model load included, before it is stopped. */
    public static final long DEFAULT_TIMEOUT_MILLIS = 60_000;

    /** The thread count Moonshine is given unless the player chooses otherwise. */
    public static final int DEFAULT_THREADS = 2;

    private static final JsonParser.Limits RESULT_LIMITS = new JsonParser.Limits(65_536, 4, 32, 4_096, 16_384, 64);

    /**
     * Where the recognizer and its model are.
     *
     * @param executable {@code sherpa-onnx-offline}
     * @param modelDirectory the Moonshine base directory, holding {@code preprocess.onnx}, {@code encode.int8.onnx},
     *     {@code uncached_decode.int8.onnx}, {@code cached_decode.int8.onnx} and {@code tokens.txt}
     * @param tempDirectory where recordings are written for the process to read
     * @param threads {@code --num-threads}, 1 to 16
     * @param timeoutMillis how long one recognition may take
     * @param environment what the process needs set, such as its library path
     */
    public record Config(Path executable, Path modelDirectory, Path tempDirectory, int threads, long timeoutMillis,
            Map<String, String> environment) {

        public Config {
            Objects.requireNonNull(executable, "executable");
            Objects.requireNonNull(modelDirectory, "modelDirectory");
            Objects.requireNonNull(tempDirectory, "tempDirectory");
            environment = Map.copyOf(environment);
            if (threads < 1 || threads > 16) {
                throw new IllegalArgumentException("threads " + threads + " is outside 1 to 16");
            }
            if (timeoutMillis <= 0) {
                throw new IllegalArgumentException("a recognition needs a positive timeout");
            }
        }

        /**
         * The usual configuration: {@value #DEFAULT_THREADS} threads, {@value #DEFAULT_TIMEOUT_MILLIS} ms, and the
         * library path this machine's loader reads pointed at sherpa-onnx's {@code lib} directory.
         *
         * @param executable {@code sherpa-onnx-offline}
         * @param libraryDirectory the directory holding {@code libonnxruntime}
         * @param modelDirectory the Moonshine base directory
         * @param tempDirectory where recordings are written
         * @return the configuration
         */
        public static Config of(Path executable, Path libraryDirectory, Path modelDirectory, Path tempDirectory) {
            return new Config(executable, modelDirectory, tempDirectory, DEFAULT_THREADS, DEFAULT_TIMEOUT_MILLIS,
                    SherpaProcess.libraryEnvironment(libraryDirectory));
        }
    }

    private final Config config;
    private final ProcessRunner runner;
    private final Executor executor;

    /**
     * @param config where the recognizer is
     * @param runner what starts its process
     * @param executor where the wait for the process runs; never the game's render thread
     */
    public SherpaMoonshineRecognizer(Config config, ProcessRunner runner, Executor executor) {
        this.config = Objects.requireNonNull(config, "config");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    @Override
    public CompletableFuture<String> transcribe(Pcm pcm, CancelToken cancel) {
        Objects.requireNonNull(pcm, "pcm");
        Objects.requireNonNull(cancel, "cancel");
        if (pcm.durationMillis() > MAX_SPEECH_MILLIS) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("a recording of "
                    + pcm.durationMillis() + " ms is longer than the " + MAX_SPEECH_MILLIS + " ms accepted"));
        }
        if (pcm.durationMillis() < MIN_SPEECH_MILLIS || pcm.peak() < SILENCE_PEAK) {
            return CompletableFuture.completedFuture("");
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return recognize(pcm, cancel);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, executor).handle((text, error) -> {
            if (error == null) {
                return text;
            }
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause()
                    : error;
            throw new CompletionException(cause instanceof UncheckedIOException ? cause.getCause() : cause);
        });
    }

    private String recognize(Pcm pcm, CancelToken cancel) throws IOException {
        cancel.check();
        Path wav = Files.createTempFile(config.tempDirectory(), "lumen-asr-", ".wav");
        try {
            WavCodec.write(pcm, wav);
            SherpaProcess.Finished finished = SherpaProcess.run(runner, spec(wav), cancel, config.timeoutMillis(),
                    "the speech recognizer");
            if (finished.exitCode() != 0) {
                throw new IOException("the speech recognizer exited " + finished.exitCode() + ": "
                        + SherpaProcess.tail(finished.stderr()));
            }
            return transcript(finished.stdout());
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    /**
     * The process to start for one recording.
     *
     * @param wav the recording
     * @return the specification
     */
    ProcessRunner.Spec spec(Path wav) {
        return new ProcessRunner.Spec(command(wav), config.tempDirectory(), config.environment(), Optional.empty());
    }

    /**
     * The command line, one argument an element. A lone {@code --} ends the options: sherpa-onnx's parser reads any
     * later argument starting with {@code --} as an option (a text {@code "--help"} printed its usage, 2026-10-24).
     *
     * @param wav the recording
     * @return the command
     */
    List<String> command(Path wav) {
        Path model = config.modelDirectory();
        return List.of(
                config.executable().toString(),
                "--print-args=false",
                "--moonshine-preprocessor=" + model.resolve("preprocess.onnx"),
                "--moonshine-encoder=" + model.resolve("encode.int8.onnx"),
                "--moonshine-uncached-decoder=" + model.resolve("uncached_decode.int8.onnx"),
                "--moonshine-cached-decoder=" + model.resolve("cached_decode.int8.onnx"),
                "--tokens=" + model.resolve("tokens.txt"),
                "--num-threads=" + config.threads(),
                "--",
                wav.toString());
    }

    /**
     * Reads the transcript from the program's standard output: the {@code text} of the last line that is a JSON
     * object.
     *
     * @param stdout what it printed
     * @return the transcript, stripped
     * @throws IOException when no line is a JSON object with a string {@code text}
     */
    static String transcript(String stdout) throws IOException {
        String[] lines = stdout.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].strip();
            if (!line.startsWith("{")) {
                continue;
            }
            JsonValue.Obj result;
            try {
                result = JsonParser.parseObject(line, RESULT_LIMITS);
            } catch (JsonParser.JsonFormatException e) {
                throw new IOException("the speech recognizer printed a result that is not JSON: " + e.getMessage(),
                        e);
            }
            return result.string("text").orElseThrow(() -> new IOException(
                    "the speech recognizer's result has no text")).strip();
        }
        throw new IOException("the speech recognizer printed no result");
    }
}
