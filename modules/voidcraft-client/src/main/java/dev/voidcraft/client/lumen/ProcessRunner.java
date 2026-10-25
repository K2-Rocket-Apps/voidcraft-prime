package dev.voidcraft.client.lumen;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Starts the ship computer's helper programs outside the game's JVM (ADR-0136 D10): {@code llama-server}, and
 * sherpa-onnx's speech recognizer and synthesizer. One seam, so every caller is tested against a fake and the real one
 * is the only place a process is made.
 *
 * <p>Arguments are passed as a list, never through a shell, so nothing a player or a model types can become a command.
 * Secrets are passed on standard input, never on the command line, where other users of the machine could read them.
 */
public interface ProcessRunner {

    /**
     * What to start.
     *
     * @param command the executable and its arguments, no shell
     * @param workingDirectory where it runs
     * @param environment extra environment variables (library paths)
     * @param stdin bytes to write to its standard input then close it, if any
     */
    record Spec(List<String> command, Path workingDirectory, Map<String, String> environment, Optional<byte[]> stdin) {

        public Spec {
            command = List.copyOf(command);
            environment = Map.copyOf(environment);
            if (command.isEmpty()) {
                throw new IllegalArgumentException("a process needs a command");
            }
        }
    }

    /** A started process. */
    interface Running {

        /** @return whether it is still running */
        boolean alive();

        /**
         * Waits for it to end, at most this long.
         *
         * @param timeoutMillis how long to wait
         * @return its exit code, empty when it is still running
         * @throws InterruptedException when interrupted
         */
        Optional<Integer> waitFor(long timeoutMillis) throws InterruptedException;

        /** @return everything it wrote to standard output so far, bounded by the runner */
        String stdout();

        /** @return everything it wrote to standard error so far, bounded by the runner */
        String stderr();

        /**
         * @return the first bytes it wrote to standard output, bounded by the runner and kept however much it writes
         *     after them; a runner that keeps only one buffer answers {@link #stdout()}
         */
        default String stdoutHead() {
            return stdout();
        }

        /**
         * @return the first bytes it wrote to standard error (a server's startup log), bounded by the runner and kept
         *     however much it writes after them; a runner that keeps only one buffer answers {@link #stderr()}
         */
        default String stderrHead() {
            return stderr();
        }

        /** @return the operating system's process id, when the runner knows it */
        default java.util.OptionalLong pid() {
            return java.util.OptionalLong.empty();
        }

        /** Ends it: politely, then forcibly. */
        void stop();
    }

    /**
     * Starts a process.
     *
     * @param spec what to start
     * @return the running process
     * @throws IOException when it cannot be started
     */
    Running start(Spec spec) throws IOException;
}
