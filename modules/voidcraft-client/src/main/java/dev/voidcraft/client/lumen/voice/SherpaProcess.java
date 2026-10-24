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
 * What the two sherpa-onnx programs share: where their native libraries are found, and running one of them to its end
 * under a cancel token and a deadline (ADR-0136 D10, D11).
 *
 * <p>Both programs exit after one job, so every recognition and every sentence is a process of its own; that costs the
 * model's load each time (measured 2026-10-24 on four cores: about three seconds a short sentence for Kokoro with both
 * lexicons, a little over one second a clip for Moonshine) and buys a native crash that ends one sentence instead of
 * the game.
 */
final class SherpaProcess {

    /** How often a waiting worker looks at its cancel token and its deadline. */
    private static final long POLL_MILLIS = 50;

    private SherpaProcess() {
    }

    /** What a finished process left. */
    record Finished(int exitCode, String stdout, String stderr) {
    }

    /**
     * The variable that tells this machine's loader where sherpa-onnx's {@code onnxruntime} is: the wheel puts the
     * programs in {@code bin/} and the libraries in {@code lib/}, so without it neither program starts. The library
     * directory goes first and whatever the variable already held is kept after it.
     *
     * @param libraryDirectory the directory holding {@code libonnxruntime}
     * @param osName {@code os.name}
     * @param current the current environment
     * @return the one variable to set
     */
    static Map<String, String> libraryEnvironment(Path libraryDirectory, String osName, Map<String, String> current) {
        String os = osName.toLowerCase(Locale.ROOT);
        String variable;
        String separator;
        if (os.startsWith("windows")) {
            variable = "PATH";
            separator = ";";
        } else if (os.startsWith("mac") || os.contains("darwin")) {
            variable = "DYLD_LIBRARY_PATH";
            separator = ":";
        } else {
            variable = "LD_LIBRARY_PATH";
            separator = ":";
        }
        String existing = current.get(variable);
        if (existing == null && variable.equals("PATH")) {
            existing = current.get("Path");
        }
        String value = libraryDirectory.toAbsolutePath().toString();
        return Map.of(variable, existing == null || existing.isEmpty() ? value : value + separator + existing);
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
     * The end of a failed process's error output, enough to name the fault without echoing everything it printed.
     *
     * @param stderr its error output
     * @return its last three non-blank lines, at most 400 characters
     */
    static String tail(String stderr) {
        List<String> lines = new ArrayList<>();
        for (String line : stderr.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line.strip());
            }
        }
        String joined = String.join(" | ", lines.subList(Math.max(0, lines.size() - 3), lines.size()));
        return joined.length() <= 400 ? joined : joined.substring(joined.length() - 400);
    }
}
