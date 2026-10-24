package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Speaks with Kokoro multi-lang v1.0 run by sherpa-onnx 2.0.0's {@code sherpa-onnx-offline-tts}, a separate process
 * (ADR-0136 D10, D11). The clip comes back as 24 kHz 16-bit mono.
 *
 * <p>The text is one argument of the command, never a shell's input, and comes after a lone {@code --}. That marker
 * is not optional: sherpa-onnx's own option parser reads an argument that starts with {@code --} as an option even
 * after the options, so without it a reply beginning {@code "--help"} printed the usage instead of speaking (measured
 * 2026-10-24). The program has no standard-input or text-file option ({@code --help} lists none), so the text cannot
 * travel any other way; it is bounded to {@value #MAX_TEXT_CHARS} characters, far inside every platform's command
 * line, and stripped of double quotes and backslashes, the two characters Windows' command-line splitting gives a
 * meaning to and that no word contains.
 *
 * <p>Both English lexicons are passed, the other accent's first and the voice's own last. sherpa-onnx skips any word
 * its lexicons lack, and each file lacks words the other has: the American one has no "engines", "reactors" or
 * "minutes", the British one no "systems", "seconds" or "weapons". When a word is in both, the last file listed wins
 * (a British voice given both still says the British "tomato"; measured from clip durations), so the voice keeps its
 * own accent and only fills its gaps from the other. The second file costs 0.8 to 1.8 s more load per process
 * (measured), which the speaker hides by synthesizing the next sentence while the last one plays.
 *
 * <p>The words the lexicons still lacked are reported to the diagnostics listener from the program's own warnings, so
 * a silent gap in a sentence has a named cause.
 */
public final class SherpaKokoroSynthesizer implements SpeechSynthesizer {

    /** The rate Kokoro speaks at. */
    public static final int SAMPLE_RATE = 24_000;

    /** The longest text one process is given; {@link SpeechText} pieces are far shorter. */
    public static final int MAX_TEXT_CHARS = 1_000;

    /** How long one sentence may take, model load included, before it is stopped. */
    public static final long DEFAULT_TIMEOUT_MILLIS = 60_000;

    /** The thread count Kokoro is given unless the player chooses otherwise. */
    public static final int DEFAULT_THREADS = 2;

    private static final Pattern SKIPPED = Pattern.compile("(?m)^.*TokenizeFromLexiconStr:\\d+ OOV word skipped: '(.*)'"
            + "\\s*$");
    private static final Pattern NOT_AN_ARGUMENT = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\"\\\\]");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    /**
     * Where the synthesizer and its model are.
     *
     * @param executable {@code sherpa-onnx-offline-tts}
     * @param modelDirectory the Kokoro directory, holding {@code model.onnx}, {@code voices.bin}, {@code tokens.txt},
     *     {@code lexicon-us-en.txt} and {@code lexicon-gb-en.txt}
     * @param tempDirectory where the process writes each clip
     * @param threads {@code --num-threads}, 1 to 16
     * @param timeoutMillis how long one sentence may take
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
                throw new IllegalArgumentException("a synthesis needs a positive timeout");
            }
        }

        /**
         * The usual configuration: {@value #DEFAULT_THREADS} threads, {@value #DEFAULT_TIMEOUT_MILLIS} ms, and the
         * library path this machine's loader reads pointed at sherpa-onnx's {@code lib} directory.
         *
         * @param executable {@code sherpa-onnx-offline-tts}
         * @param libraryDirectory the directory holding {@code libonnxruntime}
         * @param modelDirectory the Kokoro directory
         * @param tempDirectory where clips are written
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
    private final Consumer<String> diagnostics;

    /**
     * A synthesizer that reports nothing beyond its results.
     *
     * @param config where the synthesizer is
     * @param runner what starts its process
     * @param executor where the wait for the process runs; never the game's render thread
     */
    public SherpaKokoroSynthesizer(Config config, ProcessRunner runner, Executor executor) {
        this(config, runner, executor, message -> { });
    }

    /**
     * @param config where the synthesizer is
     * @param runner what starts its process
     * @param executor where the wait for the process runs; never the game's render thread
     * @param diagnostics told, in a sentence, of words that went unspoken and of a lexicon left out
     */
    public SherpaKokoroSynthesizer(Config config, ProcessRunner runner, Executor executor,
            Consumer<String> diagnostics) {
        this.config = Objects.requireNonNull(config, "config");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
    }

    @Override
    public CompletableFuture<Pcm> synthesize(String text, VoiceSettings settings, CancelToken cancel) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(cancel, "cancel");
        String argument = argumentText(text);
        if (argument.isEmpty()) {
            return CompletableFuture.completedFuture(Pcm.empty(SAMPLE_RATE));
        }
        if (argument.length() > MAX_TEXT_CHARS) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(argument.length()
                    + " characters is more than the " + MAX_TEXT_CHARS + " one synthesis accepts"));
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return speak(argument, settings, cancel);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, executor).handle((pcm, error) -> {
            if (error == null) {
                return pcm;
            }
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause()
                    : error;
            throw new CompletionException(cause instanceof UncheckedIOException ? cause.getCause() : cause);
        });
    }

    private Pcm speak(String argument, VoiceSettings settings, CancelToken cancel) throws IOException {
        cancel.check();
        Path wav = Files.createTempFile(config.tempDirectory(), "lumen-tts-", ".wav");
        try {
            SherpaProcess.Finished finished = SherpaProcess.run(runner, spec(argument, settings, wav), cancel,
                    config.timeoutMillis(), "the speech synthesizer");
            if (finished.exitCode() != 0) {
                throw new IOException("the speech synthesizer exited " + finished.exitCode() + ": "
                        + SherpaProcess.tail(finished.stderr()));
            }
            List<String> skipped = skippedWords(finished.stderr());
            if (!skipped.isEmpty()) {
                diagnostics.accept("Kokoro's lexicons have no entry for " + String.join(", ", skipped)
                        + ", so those words went unspoken");
            }
            return WavCodec.read(wav);
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    /**
     * The process to start for one piece of text.
     *
     * @param argument the text, as {@link #argumentText} left it
     * @param settings the voice and speed
     * @param wav where the clip is written
     * @return the specification
     */
    ProcessRunner.Spec spec(String argument, VoiceSettings settings, Path wav) {
        return new ProcessRunner.Spec(command(argument, settings, wav), config.tempDirectory(), config.environment(),
                Optional.empty());
    }

    /**
     * The command line, one argument an element, the text last after {@code --}.
     *
     * @param argument the text, as {@link #argumentText} left it
     * @param settings the voice and speed
     * @param wav where the clip is written
     * @return the command
     */
    List<String> command(String argument, VoiceSettings settings, Path wav) {
        Path model = config.modelDirectory();
        VoiceCatalog.Voice voice = settings.voice();
        List<String> command = new ArrayList<>();
        command.add(config.executable().toString());
        command.add("--print-args=false");
        command.add("--kokoro-model=" + model.resolve("model.onnx"));
        command.add("--kokoro-voices=" + model.resolve("voices.bin"));
        command.add("--kokoro-tokens=" + model.resolve("tokens.txt"));
        command.add("--kokoro-lexicon=" + lexicons(voice.accent()));
        command.add("--sid=" + voice.speakerId());
        command.add("--kokoro-length-scale=" + settings.lengthScale());
        command.add("--num-threads=" + config.threads());
        command.add("--output-filename=" + wav);
        command.add("--");
        command.add(argument);
        return command;
    }

    /**
     * The lexicon list for an accent: the other accent's file, then the voice's own, which wins where both have a
     * word. The option separates files with commas and has no escape, so in a directory whose path holds a comma only
     * the voice's own file can be named.
     */
    private String lexicons(VoiceCatalog.Accent accent) {
        VoiceCatalog.Accent other = accent == VoiceCatalog.Accent.US ? VoiceCatalog.Accent.GB : VoiceCatalog.Accent.US;
        String own = config.modelDirectory().resolve(accent.lexiconFileName()).toString();
        String fallback = config.modelDirectory().resolve(other.lexiconFileName()).toString();
        if (own.indexOf(',') >= 0) {
            diagnostics.accept("the Kokoro directory's path holds a comma, so only " + accent.lexiconFileName()
                    + " is read and words only " + other.lexiconFileName() + " has go unspoken");
            return own;
        }
        return fallback + "," + own;
    }

    /**
     * Makes text safe as one command-line argument: control and format characters, line breaks, double quotes and
     * backslashes become spaces, and runs of space become one.
     *
     * @param text the text
     * @return the argument, possibly empty
     */
    static String argumentText(String text) {
        return SPACE.matcher(NOT_AN_ARGUMENT.matcher(text).replaceAll(" ")).replaceAll(" ").strip();
    }

    /**
     * The words the program said it skipped, from its standard error, each once, in order.
     *
     * @param stderr its error output
     * @return the words
     */
    static List<String> skippedWords(String stderr) {
        Set<String> words = new LinkedHashSet<>();
        Matcher matcher = SKIPPED.matcher(stderr);
        while (matcher.find()) {
            words.add(matcher.group(1));
        }
        return List.copyOf(words);
    }
}
