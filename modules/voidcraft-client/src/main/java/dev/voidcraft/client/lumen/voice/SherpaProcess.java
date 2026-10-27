package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What the sherpa-onnx programs share: where their native libraries are found, and running one of them to its end
 * under a cancel token and a deadline (ADR-0136 D10, D11).
 *
 * <p>Every program exits after one job, so every recognition and every sentence is a process of its own; that costs
 * the model's load each time (measured 2026-10-24 on four cores: about three seconds a short sentence for Kokoro with
 * both lexicons, a little over one second a clip for Moonshine) and buys a native crash that ends one sentence instead
 * of the game.
 */
final class SherpaProcess {

    /** How often a waiting worker looks at its cancel token and its deadline. */
    private static final long POLL_MILLIS = 50;

    /** How much of a failed program's error output a {@link ProgramFailedException} keeps for the detail. */
    static final int DETAIL_LINES = 40;

    private SherpaProcess() {
    }

    /** What a finished process left. */
    record Finished(int exitCode, String stdout, String stderr) {
    }

    /**
     * A sherpa-onnx program that ran and exited unsuccessfully. Its message is a sentence with the end of what it
     * printed; {@link #stderr()} keeps the last {@value #DETAIL_LINES} lines of its error output, so the reason can be
     * shown in full where the player asks for it and diagnosed by {@link VoiceProblem}.
     */
    static final class ProgramFailedException extends IOException {

        private static final long serialVersionUID = 1L;

        private final String program;
        private final int exitCode;
        private final String stderr;

        ProgramFailedException(String program, int exitCode, String stderr) {
            super(program + " exited " + exitCode + exitMeaning(exitCode) + ": " + tail(stderr));
            this.program = program;
            this.exitCode = exitCode;
            this.stderr = lastLines(stderr, DETAIL_LINES);
        }

        /** @return which program, such as "the speech synthesizer" */
        String program() {
            return program;
        }

        /** @return its exit code */
        int exitCode() {
            return exitCode;
        }

        /** @return the end of its error output */
        String stderr() {
            return stderr;
        }
    }

    /**
     * The environment a sherpa-onnx program needs to find its own {@code onnxruntime} before anything else.
     *
     * <ul>
     *   <li><b>Linux and macOS.</b> The wheel puts the programs in {@code bin/} and the libraries in {@code lib/}, and
     *       the loader reads {@code LD_LIBRARY_PATH} or {@code DYLD_LIBRARY_PATH} before its system directories, so
     *       the library directory goes first in it and whatever it already held is kept after.</li>
     *   <li><b>Windows.</b> Nothing. Windows looks for a DLL in the program's own folder, then {@code System32}, and
     *       only then on {@code PATH}, and Windows ML ships an {@code onnxruntime.dll} 1.17 in {@code System32}, so a
     *       library directory on {@code PATH} is never reached: every program loaded 1.17, asked it for API version 28
     *       and crashed (Issue #526). The libraries are put beside the programs instead
     *       ({@code SherpaInstall}), which Windows searches first.</li>
     * </ul>
     *
     * @param libraryDirectory the directory holding {@code libonnxruntime}
     * @param osName {@code os.name}
     * @param current the current environment
     * @return the variables to set, empty on Windows
     */
    static Map<String, String> libraryEnvironment(Path libraryDirectory, String osName, Map<String, String> current) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return Map.of();
        }
        String variable = os.startsWith("mac") || os.contains("darwin") ? "DYLD_LIBRARY_PATH" : "LD_LIBRARY_PATH";
        String existing = current.get(variable);
        String value = libraryDirectory.toAbsolutePath().toString();
        return Map.of(variable, existing == null || existing.isEmpty() ? value : value + ":" + existing);
    }

    /** @return {@link #libraryEnvironment(Path, String, Map)} for this machine */
    static Map<String, String> libraryEnvironment(Path libraryDirectory) {
        return libraryEnvironment(libraryDirectory, System.getProperty("os.name", ""), System.getenv());
    }

    /**
     * Runs a process to its end. Cancelling the token stops the process at once from whichever thread cancels, and
     * this then throws {@link CancelToken.CancelledException}; a process still running at the deadline is stopped and
     * reported as timed out.
     *
     * @param runner what starts it
     * @param spec what to start
     * @param cancel the caller's token
     * @param timeoutMillis the deadline
     * @param what its name, for messages
     * @return what it left
     * @throws IOException when it cannot be started or does not finish in time
     */
    static Finished run(ProcessRunner runner, ProcessRunner.Spec spec, CancelToken cancel, long timeoutMillis,
            String what) throws IOException {
        cancel.check();
        ProcessRunner.Running running = runner.start(spec);
        // The hook outlives this call on a long-lived token, so it holds the process only until the process ends.
        AtomicReference<ProcessRunner.Running> held = new AtomicReference<>(running);
        cancel.onCancel(() -> {
            ProcessRunner.Running process = held.getAndSet(null);
            if (process != null) {
                process.stop();
            }
        });
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        try {
            while (true) {
                if (cancel.cancelled()) {
                    running.stop();
                    throw new CancelToken.CancelledException();
                }
                long left = (deadline - System.nanoTime()) / 1_000_000L;
                if (left <= 0) {
                    running.stop();
                    throw new IOException(what + " did not finish within " + timeoutMillis + " ms");
                }
                Optional<Integer> exit = running.waitFor(Math.min(left, POLL_MILLIS));
                if (exit.isPresent()) {
                    cancel.check();
                    return new Finished(exit.get(), running.stdout(), running.stderr());
                }
            }
        } catch (InterruptedException e) {
            running.stop();
            Thread.currentThread().interrupt();
            throw new InterruptedIOException(what + " was interrupted");
        } finally {
            held.set(null);
        }
    }

    /**
     * Runs a process and requires it to succeed.
     *
     * @return what it left, when it exited 0
     * @throws ProgramFailedException when it exited with anything else
     * @see #run
     */
    static Finished runOk(ProcessRunner runner, ProcessRunner.Spec spec, CancelToken cancel, long timeoutMillis,
            String what) throws IOException {
        Finished finished = run(runner, spec, cancel, timeoutMillis, what);
        if (finished.exitCode() != 0) {
            throw new ProgramFailedException(what, finished.exitCode(), finished.stderr());
        }
        return finished;
    }

    /**
     * What a Windows exit code says, when it is one of the system's own failure codes rather than the program's.
     *
     * @param exitCode an exit code
     * @return such as {@code " (0xC0000005, a crash)"}, or empty
     */
    static String exitMeaning(int exitCode) {
        String meaning = switch (exitCode) {
            case 0xC0000005 -> "a crash";
            case 0xC0000135 -> "a library it needs was not found";
            case 0xC000007B -> "a library it loaded is for another processor";
            case 0xC0000409 -> "it stopped itself after a fatal error";
            case 0xC0000139 -> "a library it loaded lacks a function it needs";
            default -> "";
        };
        return meaning.isEmpty() ? "" : String.format(Locale.ROOT, " (0x%08X, %s)", exitCode, meaning);
    }

    /**
     * The end of a failed process's error output, enough to name the fault without echoing everything it printed.
     *
     * @param stderr its error output
     * @return its last three non-blank lines, at most 400 characters
     */
    static String tail(String stderr) {
        String joined = String.join(" | ", nonBlank(stderr, 3));
        return joined.length() <= 400 ? joined : joined.substring(joined.length() - 400);
    }

    /**
     * @param text a program's output
     * @param count how many lines
     * @return its last {@code count} non-blank lines, one a line
     */
    static String lastLines(String text, int count) {
        return String.join("\n", nonBlank(text, count));
    }

    private static List<String> nonBlank(String text, int count) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line.strip());
            }
        }
        return lines.subList(Math.max(0, lines.size() - count), lines.size());
    }
}
