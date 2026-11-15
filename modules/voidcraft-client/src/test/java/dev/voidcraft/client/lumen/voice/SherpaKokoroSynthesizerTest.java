package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeProcess;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeRunner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SherpaKokoroSynthesizerTest {

    private static final Path MODEL = Path.of("/models/kokoro");
    /** Written as the platform writes it, so the expected command holds on Windows as on Linux. */
    private static final Path EXE = Path.of("/opt/sherpa/bin/sherpa-onnx-offline-tts");
    private static final Pcm CLIP = new Pcm(24_000, VoiceFakes.tone(24_000, 180, 0.4, 2_400));

    @TempDir
    Path temp;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<String> diagnostics = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("the command: Kokoro's files, both lexicons, own last, its sid, then -- and the text")
    void command() throws Exception {
        FakeRunner runner = writing(CLIP, "");
        VoiceSettings heart = VoiceSettings.defaults().withEnabled(true);
        Pcm pcm = synthesizer(runner, MODEL).synthesize("Shields are holding.", heart, CancelToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertEquals(CLIP, pcm, "the clip is the WAV the process wrote");
        List<String> command = runner.started.get(0).command();
        Path wav = output(command);
        assertEquals(List.of(EXE.toString(), "--print-args=false",
                "--kokoro-model=" + MODEL.resolve("model.onnx"), "--kokoro-voices=" + MODEL.resolve("voices.bin"),
                "--kokoro-tokens=" + MODEL.resolve("tokens.txt"),
                "--kokoro-lexicon=" + MODEL.resolve("lexicon-gb-en.txt") + "," + MODEL.resolve("lexicon-us-en.txt"),
                "--sid=3", "--kokoro-length-scale=1.0", "--num-threads=2", "--output-filename=" + wav, "--",
                "Shields are holding."), command);
        assertEquals(temp, wav.getParent());
        assertFalse(Files.exists(wav), "the clip's file is deleted once it is read");

        synthesizer(runner, MODEL).synthesize("Hull holding.", heart.withVoice("bm_george").withSpeed(1.5),
                CancelToken.NONE).get(5, TimeUnit.SECONDS);
        List<String> george = runner.started.get(1).command();
        assertTrue(george.contains("--sid=26"), george.toString());
        assertTrue(george.contains("--kokoro-lexicon=" + MODEL.resolve("lexicon-us-en.txt") + ","
                + MODEL.resolve("lexicon-gb-en.txt")), "a British voice reads its own lexicon last: " + george);
    }

    @Test
    @DisplayName("the length scale passed is exactly 1 / speed at every speed offered")
    void lengthScale() throws Exception {
        FakeRunner runner = writing(CLIP, "");
        SherpaKokoroSynthesizer synthesizer = synthesizer(runner, MODEL);
        double[] speeds = {0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0};
        for (double speed : speeds) {
            VoiceSettings settings = VoiceSettings.defaults().withSpeed(speed);
            synthesizer.synthesize("Ready.", settings, CancelToken.NONE).get(5, TimeUnit.SECONDS);
        }
        for (int i = 0; i < speeds.length; i++) {
            String scale = option(runner.started.get(i).command(), "--kokoro-length-scale=");
            assertEquals(1.0 / speeds[i], Double.parseDouble(scale), 0.0, "speed " + speeds[i]);
        }
    }

    @Test
    @DisplayName("text that a shell would act on is one argument, after --, exactly as written")
    void textIsNeverACommand() throws Exception {
        FakeRunner runner = writing(CLIP, "");
        String hostile = "$(rm -rf ~); `reboot` | tee /etc/passwd > /dev/null && echo $HOME * %PATH% ^& calc";
        synthesizer(runner, MODEL).synthesize(hostile, VoiceSettings.defaults(), CancelToken.NONE)
                .get(5, TimeUnit.SECONDS);
        List<String> command = runner.started.get(0).command();
        assertEquals(12, command.size(), "no word of the text became an argument of its own");
        assertEquals("--", command.get(10));
        assertEquals(hostile, command.get(11));
    }

    @Test
    @DisplayName("text that looks like an option comes after the -- that ends the options")
    void optionLikeText() throws Exception {
        FakeRunner runner = writing(CLIP, "");
        String sneaky = "--output-filename=/etc/passwd --help";
        synthesizer(runner, MODEL).synthesize(sneaky, VoiceSettings.defaults(), CancelToken.NONE)
                .get(5, TimeUnit.SECONDS);
        List<String> command = runner.started.get(0).command();
        int marker = command.indexOf("--");
        assertEquals(command.size() - 2, marker, "the end-of-options marker is the second-last argument");
        assertEquals(sneaky, command.get(command.size() - 1));
        long outputs = command.subList(0, marker).stream().filter(arg -> arg.startsWith("--output-filename=")).count();
        assertEquals(1, outputs, "only the synthesizer's own output option is before the marker");
    }

    @Test
    @DisplayName("line breaks, control characters, double quotes and backslashes are taken out of the argument")
    void argumentText() {
        assertEquals("say hi n now ok", SherpaKokoroSynthesizer.argumentText("say \"hi\"\\n\nnow\u0000\u200b ok\r"));
        assertEquals("plain words, stay.", SherpaKokoroSynthesizer.argumentText("  plain   words, stay.  "));
        assertEquals("", SherpaKokoroSynthesizer.argumentText("\"\\\n\t"));
    }

    @Test
    @DisplayName("nothing to say starts no process, and a text past the limit is refused")
    void emptyAndTooLong() throws Exception {
        FakeRunner runner = writing(CLIP, "");
        SherpaKokoroSynthesizer synthesizer = synthesizer(runner, MODEL);
        assertEquals(Pcm.empty(24_000), synthesizer.synthesize(" \n ", VoiceSettings.defaults(), CancelToken.NONE)
                .get());
        ExecutionException refused = assertThrows(ExecutionException.class, () -> synthesizer.synthesize(
                "a".repeat(SherpaKokoroSynthesizer.MAX_TEXT_CHARS + 1), VoiceSettings.defaults(), CancelToken.NONE)
                .get());
        assertInstanceOf(IllegalArgumentException.class, refused.getCause());
        assertTrue(runner.started.isEmpty());
    }

    @Test
    @DisplayName("words the lexicons lack are named from the program's own warnings, each once")
    void skippedWords() throws Exception {
        String stderr = "Number of threads: 2\n"
                + "/workspace/sherpa-onnx/csrc/offline-tts-kokoro-impl.h:TokenizeFromLexiconStr:747 OOV word skipped:"
                + " 'phasers'\n"
                + "/workspace/sherpa-onnx/csrc/offline-tts-kokoro-impl.h:TokenizeFromLexiconStr:747 OOV word skipped:"
                + " 'Voidcraft'\n"
                + "/workspace/sherpa-onnx/csrc/offline-tts-kokoro-impl.h:TokenizeFromLexiconStr:747 OOV word skipped:"
                + " 'phasers'\n"
                + "The text is: Fire phasers at the Voidcraft. Speaker ID: 3\n";
        assertEquals(List.of("phasers", "Voidcraft"), SherpaKokoroSynthesizer.skippedWords(stderr));
        synthesizer(writing(CLIP, stderr), MODEL).synthesize("Fire phasers at the Voidcraft.",
                VoiceSettings.defaults(), CancelToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(List.of("Kokoro's lexicons have no entry for phasers, Voidcraft, so those words went unspoken"),
                diagnostics);
        assertEquals(List.of(), SherpaKokoroSynthesizer.skippedWords("The text is: OOV word skipped: 'x'\n"),
                "a text that only mentions the warning is not one");
    }

    @Test
    @DisplayName("a Kokoro directory whose path holds a comma reads only the voice's own lexicon, and says so")
    void commaInPath() throws Exception {
        Path awkward = Path.of("/home/Smith, J/kokoro");
        FakeRunner runner = writing(CLIP, "");
        synthesizer(runner, awkward).synthesize("Ready.", VoiceSettings.defaults(), CancelToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertEquals(awkward.resolve("lexicon-us-en.txt").toString(),
                option(runner.started.get(0).command(), "--kokoro-lexicon="));
        assertEquals(1, diagnostics.size());
        assertTrue(diagnostics.get(0).contains("comma"), diagnostics.get(0));
    }

    @Test
    @DisplayName("a failing process is reported with its exit code, and its file is still deleted")
    void failingProcess() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> FakeProcess.exited(255, "", "lexicon-gb-en.txt: No such file\n"));
        ExecutionException failed = assertThrows(ExecutionException.class, () -> synthesizer(runner, MODEL)
                .synthesize("Ready.", VoiceSettings.defaults(), CancelToken.NONE).get(5, TimeUnit.SECONDS));
        IOException failure = assertInstanceOf(IOException.class, failed.getCause());
        assertTrue(failure.getMessage().contains("exited 255"), failure.getMessage());
        assertTrue(failure.getMessage().contains("No such file"), failure.getMessage());
        assertTempEmpty();
    }

    @Test
    @DisplayName("a clip that is not a valid WAV is refused rather than played")
    void malformedOutput() throws Exception {
        FakeRunner runner = new FakeRunner(spec -> {
            try {
                Files.write(output(spec.command()), new byte[] {'R', 'I', 'F', 'F'});
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return FakeProcess.exited(0, "", "");
        });
        ExecutionException failed = assertThrows(ExecutionException.class, () -> synthesizer(runner, MODEL)
                .synthesize("Ready.", VoiceSettings.defaults(), CancelToken.NONE).get(5, TimeUnit.SECONDS));
        assertInstanceOf(WavCodec.MalformedWavException.class, failed.getCause());
        assertTempEmpty();
    }

    @Test
    @DisplayName("cancelling stops the process at once")
    void cancel() throws Exception {
        FakeProcess process = FakeProcess.hanging();
        CancelToken cancel = new CancelToken();
        CompletableFuture<Pcm> clip = synthesizer(new FakeRunner(spec -> process), MODEL)
                .synthesize("A long sentence.", VoiceSettings.defaults(), cancel);
        assertTrue(process.waiting.await(5, TimeUnit.SECONDS));
        cancel.cancel();
        ExecutionException failed = assertThrows(ExecutionException.class, () -> clip.get(5, TimeUnit.SECONDS));
        assertInstanceOf(CancelToken.CancelledException.class, failed.getCause());
        assertTrue(process.stops.get() >= 1);
        assertTempEmpty();
    }

    @Test
    @DisplayName("Linux and macOS get their loader's library path, keeping what it held; Windows gets nothing")
    void libraryEnvironment() {
        Path lib = Path.of("/opt/sherpa/lib").toAbsolutePath();
        assertEquals(Map.of("LD_LIBRARY_PATH", lib + ":/usr/lib"), SherpaProcess.libraryEnvironment(lib, "Linux",
                Map.of("LD_LIBRARY_PATH", "/usr/lib")));
        assertEquals(Map.of("LD_LIBRARY_PATH", lib.toString()), SherpaProcess.libraryEnvironment(lib, "Linux",
                Map.of()));
        assertEquals(Map.of("DYLD_LIBRARY_PATH", lib.toString()), SherpaProcess.libraryEnvironment(lib, "Mac OS X",
                Map.of()));
        // Issue #526: Windows looks in System32 before PATH, and found Windows ML's onnxruntime.dll 1.17 there; the
        // libraries are beside the programs instead (SherpaInstall), which is searched first, and PATH is left alone.
        assertEquals(Map.of(), SherpaProcess.libraryEnvironment(lib, "Windows 11", Map.of("Path", "C:\\Windows")));
    }

    @Test
    @DisplayName("a failed run keeps its exit code and the end of its error output, and names Windows' crash codes")
    void programFailure() {
        StringBuilder stderr = new StringBuilder();
        for (int i = 1; i <= 60; i++) {
            stderr.append("line ").append(i).append('\n');
        }
        stderr.append("The requested API version [28] is not available\n");
        SherpaProcess.ProgramFailedException failed = new SherpaProcess.ProgramFailedException("the speech synthesizer",
                0xC0000005, stderr.toString());
        assertEquals(0xC0000005, failed.exitCode());
        assertTrue(failed.getMessage().startsWith("the speech synthesizer exited -1073741819 (0xC0000005, a crash): "),
                failed.getMessage());
        List<String> kept = failed.stderr().lines().toList();
        assertEquals(SherpaProcess.DETAIL_LINES, kept.size());
        assertEquals("The requested API version [28] is not available", kept.get(kept.size() - 1));
        assertEquals("", SherpaProcess.exitMeaning(255));
        assertTrue(SherpaProcess.exitMeaning(0xC0000135).contains("not found"));
    }

    private SherpaKokoroSynthesizer synthesizer(FakeRunner runner, Path model) {
        SherpaKokoroSynthesizer.Config config = new SherpaKokoroSynthesizer.Config(
                EXE, model, temp, 2, 5_000,
                Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib"));
        return new SherpaKokoroSynthesizer(config, runner, executor, diagnostics::add);
    }

    /** A runner whose process writes the given clip where it was told to, and prints the given error output. */
    private static FakeRunner writing(Pcm clip, String stderr) {
        return new FakeRunner(spec -> {
            try {
                WavCodec.write(clip, output(spec.command()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return FakeProcess.exited(0, "", stderr);
        });
    }

    private static Path output(List<String> command) {
        return Path.of(option(command, "--output-filename="));
    }

    private static String option(List<String> command, String prefix) {
        return command.stream().filter(arg -> arg.startsWith(prefix)).findFirst().orElseThrow()
                .substring(prefix.length());
    }

    private void assertTempEmpty() throws IOException {
        try (Stream<Path> files = Files.list(temp)) {
            assertEquals(List.of(), files.toList(), "no temporary file is left");
        }
    }
}
