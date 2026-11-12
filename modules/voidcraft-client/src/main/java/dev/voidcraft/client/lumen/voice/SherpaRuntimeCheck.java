package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The first half of the voice runtime's check before first use (Issue #526): {@code sherpa-onnx-version}, which loads
 * the same {@code onnxruntime} library every other sherpa-onnx program loads and prints both versions. It takes about
 * 30 ms (measured 2026-10-24 on Windows), so it is run every session, before any other program.
 *
 * <p>A wrong library does not stop it: on Windows with sherpa-onnx's own {@code onnxruntime.dll} not beside it, it
 * printed {@code onnxruntime version : 1.17.1} and exited 0, where every other program then asked that 1.17 for API
 * version 28 and crashed. So the version it prints is checked here, against the API sherpa-onnx 2.0.0 needs: any
 * ONNX Runtime 1.{@value #MIN_ONNX_RUNTIME_MINOR} or later offers it.
 */
public final class SherpaRuntimeCheck {

    /** The ONNX Runtime the sherpa-onnx 2.0.0 wheels carry, as their {@code sherpa-onnx-version} printed it. */
    public static final String SHIPPED_ONNX_RUNTIME = "1.28.2";

    /** The oldest ONNX Runtime minor version with API 28, the one sherpa-onnx 2.0.0 asks for. */
    public static final int MIN_ONNX_RUNTIME_MINOR = 28;

    /** How long the version program may take; it loads no model. */
    public static final long TIMEOUT_MILLIS = 15_000;

    private static final Pattern SHERPA = Pattern.compile("(?m)^\\s*sherpa-onnx version\\s*:\\s*(\\S+)\\s*$");
    private static final Pattern ORT = Pattern.compile("(?m)^\\s*onnxruntime version\\s*:\\s*(\\S+)\\s*$");
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)(?:\\..*)?");

    private SherpaRuntimeCheck() {
    }

    /**
     * What the version program reported.
     *
     * @param sherpaOnnx sherpa-onnx's version, such as {@code 2.0.0}
     * @param onnxRuntime the loaded ONNX Runtime's, such as {@code 1.28.2}
     */
    public record Versions(String sherpaOnnx, String onnxRuntime) {

        public Versions {
            Objects.requireNonNull(sherpaOnnx, "sherpaOnnx");
            Objects.requireNonNull(onnxRuntime, "onnxRuntime");
        }
    }

    /**
     * Runs {@code sherpa-onnx-version} with the library path the other programs get, and checks the ONNX Runtime it
     * loaded.
     *
     * @param runner starts the program
     * @param program {@code sherpa-onnx-version}
     * @param libraryDirectory where sherpa-onnx's libraries are
     * @param workingDirectory where it runs
     * @param cancel stops it
     * @return the versions
     * @throws IOException when it cannot run, prints no versions, or loaded an ONNX Runtime too old for sherpa-onnx
     *     ({@link VoiceProblem.IncompatibleRuntimeException})
     */
    public static Versions run(ProcessRunner runner, Path program, Path libraryDirectory, Path workingDirectory,
            CancelToken cancel) throws IOException {
        return run(runner, program, workingDirectory, SherpaProcess.libraryEnvironment(libraryDirectory), cancel);
    }

    static Versions run(ProcessRunner runner, Path program, Path workingDirectory, Map<String, String> environment,
            CancelToken cancel) throws IOException {
        SherpaProcess.Finished finished = SherpaProcess.runOk(runner, new ProcessRunner.Spec(
                List.of(program.toString()), workingDirectory, environment, Optional.empty()), cancel,
                TIMEOUT_MILLIS, "sherpa-onnx-version");
        Versions versions = parse(finished.stdout() + "\n" + finished.stderr()).orElseThrow(() -> new IOException(
                "sherpa-onnx-version printed no versions: " + SherpaProcess.tail(finished.stdout())));
        if (!compatible(versions.onnxRuntime())) {
            throw new VoiceProblem.IncompatibleRuntimeException(versions.onnxRuntime(), SHIPPED_ONNX_RUNTIME);
        }
        return versions;
    }

    /**
     * Reads the program's report.
     *
     * @param output what it printed
     * @return both versions, empty when either line is missing
     */
    static Optional<Versions> parse(String output) {
        Matcher sherpa = SHERPA.matcher(output);
        Matcher ort = ORT.matcher(output);
        if (!sherpa.find() || !ort.find()) {
            return Optional.empty();
        }
        return Optional.of(new Versions(sherpa.group(1), ort.group(1)));
    }

    /**
     * @param onnxRuntime a version such as {@code 1.28.2}
     * @return whether it offers the API sherpa-onnx 2.0.0 asks for
     */
    static boolean compatible(String onnxRuntime) {
        Matcher version = VERSION.matcher(onnxRuntime);
        if (!version.matches()) {
            return false;
        }
        int major = Integer.parseInt(version.group(1));
        int minor = Integer.parseInt(version.group(2));
        return major > 1 || (major == 1 && minor >= MIN_ONNX_RUNTIME_MINOR);
    }
}
