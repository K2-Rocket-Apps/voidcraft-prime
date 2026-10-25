package dev.voidcraft.client.lumen;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * The one place the ship computer makes an operating-system process (ADR-0136 D10): {@code llama-server}, sherpa-onnx's
 * recognizer and synthesizer, and the credential tools. Everything else is tested against a fake {@link ProcessRunner}.
 *
 * <p>The command goes to {@link ProcessBuilder} as a list and never through a shell, so nothing a player or a model
 * types can become a command. Standard output and standard error are each drained on a daemon thread into a buffer that
 * keeps only the last {@value #CAPTURE_LIMIT_BYTES} bytes: {@code llama-server} logs every request for as long as it
 * runs, and an unbounded capture would be a slow leak in a game left open all evening. The first
 * {@value #HEAD_LIMIT_BYTES} bytes of each are kept as well, so a server's startup log (where {@code llama-server} says
 * which device it put the model on) survives however long it runs. Draining both pipes also stops a chatty child
 * blocking on a full pipe.
 *
 * <p>Standard input is written on a daemon thread and then closed, so a child that never reads it cannot stall the
 * caller, and a child that reads to end of input (the credential tools) sees the end. With no input the pipe is closed
 * at once.
 */
public final class SystemProcessRunner implements ProcessRunner {

    /** How much of each of standard output and standard error is kept: the most recent bytes. */
    public static final int CAPTURE_LIMIT_BYTES = 64 * 1024;

    /**
     * How much of the start of each of standard output and standard error is kept: {@code llama-server}'s startup log
     * at {@code -lv 4} was 20 to 35 KB on b11840.
     */
    public static final int HEAD_LIMIT_BYTES = 128 * 1024;

    /** How long {@link Running#stop()} waits after asking politely before it kills. */
    public static final long STOP_GRACE_MILLIS = 2_000;

    /** How long {@link Running#waitFor} waits, once the process has ended, for its last output to be drained. */
    private static final long DRAIN_MILLIS = 1_000;

    private final boolean windows;
    private final String pathSeparator;

    /** A runner for the operating system the game is running on. */
    public SystemProcessRunner() {
        this(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));
    }

    SystemProcessRunner(boolean windows) {
        this.windows = windows;
        this.pathSeparator = windows ? ";" : ":";
    }

    @Override
    public Running start(Spec spec) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(spec.command());
        builder.directory(spec.workingDirectory().toFile());
        mergeEnvironment(builder.environment(), spec.environment(), pathSeparator, windows);
        Process process = builder.start();
        SystemRunning running = new SystemRunning(process);
        running.out.start();
        running.err.start();
        if (spec.stdin().isPresent()) {
            byte[] input = spec.stdin().get();
            Thread writer = new Thread(() -> writeAndClose(process.getOutputStream(), input),
                    "lumen-process-stdin-" + process.pid());
            writer.setDaemon(true);
            writer.start();
        } else {
            closeQuietly(process.getOutputStream());
        }
        return running;
    }

    /**
     * Adds the caller's variables to the inherited environment. A search-path variable is prepended to what the child
     * would inherit rather than replacing it, so a runtime's directory comes first and the system's own directories
     * still follow: {@code LD_LIBRARY_PATH} on Linux, {@code DYLD_LIBRARY_PATH} on macOS, {@code PATH} everywhere.
     * Windows' own environment map ignores case, so {@code Path} is found too.
     *
     * <p>On Windows {@code PATH} is not where a program's own libraries can be put first: Windows looks in the
     * program's folder and then in {@code System32} before {@code PATH}, so a DLL of the same name in
     * {@code System32} wins (Windows ML's {@code onnxruntime.dll} 1.17 did, against sherpa-onnx's 1.28; Issue #526). A
     * runtime whose libraries must win is installed with them beside its programs instead.
     *
     * @param target the environment the child will start with, changed in place
     * @param extra the caller's variables
     * @param separator the platform's path-list separator
     * @param windows whether variable names ignore case
     */
    static void mergeEnvironment(Map<String, String> target, Map<String, String> extra, String separator,
            boolean windows) {
        for (Map.Entry<String, String> entry : extra.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            String inherited = target.get(key);
            if (isSearchPath(key, windows) && inherited != null && !inherited.isEmpty() && !value.isEmpty()) {
                target.put(key, value + separator + inherited);
            } else {
                target.put(key, value);
            }
        }
    }

    /**
     * @param key a variable name
     * @param windows whether names ignore case
     * @return whether the variable is a list of directories searched in order
     */
    static boolean isSearchPath(String key, boolean windows) {
        if (windows) {
            return key.equalsIgnoreCase("PATH");
        }
        return List.of("PATH", "LD_LIBRARY_PATH", "DYLD_LIBRARY_PATH", "DYLD_FALLBACK_LIBRARY_PATH").contains(key);
    }

    private static void writeAndClose(OutputStream stdin, byte[] input) {
        try (OutputStream out = stdin) {
            out.write(input);
            out.flush();
        } catch (IOException ignored) {
            // The child closed its input or ended first; what it did with what it read is in its exit code.
        }
    }

    private static void closeQuietly(OutputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // Nothing was written, so there is nothing to lose.
        }
    }

    /** A started operating-system process and the two threads draining its output. */
    private static final class SystemRunning implements Running {

        private final Process process;
        private final TailBuffer stdout = new TailBuffer(CAPTURE_LIMIT_BYTES);
        private final TailBuffer stderr = new TailBuffer(CAPTURE_LIMIT_BYTES);
        private final HeadBuffer stdoutHead = new HeadBuffer(HEAD_LIMIT_BYTES);
        private final HeadBuffer stderrHead = new HeadBuffer(HEAD_LIMIT_BYTES);
        private final Thread out;
        private final Thread err;

        SystemRunning(Process process) {
            this.process = process;
            this.out = drainer(process.getInputStream(), stdout, stdoutHead, "lumen-process-out-" + process.pid());
            this.err = drainer(process.getErrorStream(), stderr, stderrHead, "lumen-process-err-" + process.pid());
        }

        private static Thread drainer(InputStream stream, TailBuffer into, HeadBuffer head, String name) {
            Thread thread = new Thread(() -> {
                byte[] chunk = new byte[8_192];
                try (InputStream in = stream) {
                    int read;
                    while ((read = in.read(chunk)) >= 0) {
                        into.append(chunk, read);
                        head.append(chunk, read);
                    }
                } catch (IOException ignored) {
                    // The pipe closed under us when the process was killed; what was read is kept.
                }
            }, name);
            thread.setDaemon(true);
            return thread;
        }

        @Override
        public boolean alive() {
            return process.isAlive();
        }

        @Override
        public Optional<Integer> waitFor(long timeoutMillis) throws InterruptedException {
            boolean ended = timeoutMillis <= 0 ? !process.isAlive()
                    : process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!ended) {
                return Optional.empty();
            }
            // The output of a process that has ended is complete once the drainers reach end of stream.
            out.join(DRAIN_MILLIS);
            err.join(DRAIN_MILLIS);
            return Optional.of(process.exitValue());
        }

        @Override
        public String stdout() {
            return stdout.text();
        }

        @Override
        public String stderr() {
            return stderr.text();
        }

        @Override
        public String stdoutHead() {
            return stdoutHead.text();
        }

        @Override
        public String stderrHead() {
            return stderrHead.text();
        }

        @Override
        public java.util.OptionalLong pid() {
            return java.util.OptionalLong.of(process.pid());
        }

        @Override
        public void stop() {
            if (!process.isAlive()) {
                return;
            }
            // Children are found before the parent goes: once it has gone they are re-parented and lost to us.
            List<ProcessHandle> children = process.descendants().toList();
            process.destroy();
            children.forEach(ProcessHandle::destroy);
            try {
                if (!process.waitFor(STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException interrupted) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                children.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
            }
        }
    }

    /** The first {@code capacity} bytes written to it; everything after them is dropped. */
    static final class HeadBuffer {

        private final byte[] bytes;
        private int size;

        HeadBuffer(int capacity) {
            this.bytes = new byte[capacity];
        }

        synchronized void append(byte[] chunk, int length) {
            int copied = Math.min(length, bytes.length - size);
            if (copied > 0) {
                System.arraycopy(chunk, 0, bytes, size, copied);
                size += copied;
            }
        }

        synchronized String text() {
            // A cut through a multi-byte character at the end decodes to a replacement character, not an error.
            return new String(bytes, 0, size, StandardCharsets.UTF_8);
        }
    }

    /** The last {@code capacity} bytes written to it, in order. */
    static final class TailBuffer {

        private final byte[] ring;
        private long written;

        TailBuffer(int capacity) {
            this.ring = new byte[capacity];
        }

        synchronized void append(byte[] bytes, int length) {
            int capacity = ring.length;
            // Of a chunk larger than the whole ring only its tail could survive, so only its tail is copied.
            for (int i = Math.max(0, length - capacity); i < length; i++) {
                ring[(int) (written % capacity)] = bytes[i];
                written++;
            }
        }

        synchronized String text() {
            int capacity = ring.length;
            int size = (int) Math.min(written, capacity);
            byte[] copy = new byte[size];
            long start = written - size;
            for (int i = 0; i < size; i++) {
                copy[i] = ring[(int) ((start + i) % capacity)];
            }
            // A cut through a multi-byte character at the start decodes to a replacement character, not an error.
            return new String(copy, StandardCharsets.UTF_8);
        }
    }
}
