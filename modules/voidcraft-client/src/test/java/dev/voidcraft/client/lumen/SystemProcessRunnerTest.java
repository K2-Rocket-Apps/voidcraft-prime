package dev.voidcraft.client.lumen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: the one real process runner starts helpers without a shell, bounds their output and stops them. */
class SystemProcessRunnerTest {

    private final SystemProcessRunner runner = new SystemProcessRunner();

    @TempDir
    Path directory;

    private ProcessRunner.Running start(List<String> command, Map<String, String> environment,
            Optional<byte[]> stdin) throws Exception {
        return runner.start(new ProcessRunner.Spec(command, directory, environment, stdin));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("standard output, standard error and the exit code are kept apart")
    void capturesBothStreams() throws Exception {
        ProcessRunner.Running running = start(List.of("/bin/sh", "-c", "printf out; printf err >&2; exit 3"),
                Map.of(), Optional.empty());
        assertEquals(Optional.of(3), running.waitFor(10_000));
        assertEquals("out", running.stdout());
        assertEquals("err", running.stderr());
        assertEquals("out", running.stdoutHead(), "the start of each stream is kept apart from its tail");
        assertEquals("err", running.stderrHead());
        assertFalse(running.alive());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("standard input is written whole and then closed, so a reader sees its end")
    void writesThenClosesStdin() throws Exception {
        byte[] input = "first line\nsecond \"quoted\" line".getBytes(StandardCharsets.UTF_8);
        ProcessRunner.Running running = start(List.of("/bin/cat"), Map.of(), Optional.of(input));
        assertEquals(Optional.of(0), running.waitFor(10_000));
        assertEquals("first line\nsecond \"quoted\" line", running.stdout());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("with no input the pipe is closed at once: a reader does not wait forever")
    void noStdinIsEndOfInput() throws Exception {
        ProcessRunner.Running running = start(List.of("/bin/cat"), Map.of(), Optional.empty());
        assertEquals(Optional.of(0), running.waitFor(10_000));
        assertEquals("", running.stdout());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("only the last 64 KiB of a chatty child's output is kept")
    void captureIsBounded() throws Exception {
        ProcessRunner.Running running = start(List.of("/bin/sh", "-c",
                "i=0; while [ $i -lt 20000 ]; do echo \"line-$i\"; i=$((i+1)); done; echo done >&2"),
                Map.of(), Optional.empty());
        assertEquals(Optional.of(0), running.waitFor(60_000));
        String out = running.stdout();
        assertTrue(out.length() <= SystemProcessRunner.CAPTURE_LIMIT_BYTES, "bounded: " + out.length());
        assertTrue(out.length() > SystemProcessRunner.CAPTURE_LIMIT_BYTES - 16, "the buffer is used to its end");
        assertTrue(out.endsWith("line-19999\n"), "the newest output is the part kept");
        assertFalse(out.contains("\nline-0\n"), "the oldest output is the part dropped");
        assertEquals("done\n", running.stderr());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("stop ends a process that honours a polite request at once")
    void stopEndsAProcess() throws Exception {
        ProcessRunner.Running running = start(List.of("/bin/sleep", "60"), Map.of(), Optional.empty());
        assertTrue(running.alive());
        long started = System.nanoTime();
        running.stop();
        assertFalse(running.alive());
        assertTrue(System.nanoTime() - started < 2_000_000_000L, "a polite stop needs no forced kill");
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("stop kills a process ignoring SIGTERM after the grace period, and its children with it")
    void stopForcesAStubbornProcessAndItsChildren() throws Exception {
        Set<Long> before = ProcessHandle.current().descendants().map(ProcessHandle::pid).collect(Collectors.toSet());
        ProcessRunner.Running running = start(List.of("/bin/sh", "-c", "trap '' TERM; /bin/sleep 60 & wait"),
                Map.of(), Optional.empty());
        List<ProcessHandle> family = List.of();
        for (int i = 0; i < 100 && family.size() < 2; i++) {
            Thread.sleep(20);
            family = ProcessHandle.current().descendants().filter(p -> !before.contains(p.pid())).toList();
        }
        assertEquals(2, family.size(), "the shell and its sleeping child are running");
        long started = System.nanoTime();
        running.stop();
        long elapsed = System.nanoTime() - started;
        assertFalse(running.alive());
        assertTrue(elapsed >= SystemProcessRunner.STOP_GRACE_MILLIS * 1_000_000L - 100_000_000L,
                "the polite request is given its grace first");
        assertTrue(elapsed < 3 * SystemProcessRunner.STOP_GRACE_MILLIS * 1_000_000L, "then it is killed");
        for (ProcessHandle member : family) {
            member.onExit().get();
            assertFalse(member.isAlive(), "no child outlives the stop: " + member.pid());
        }
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("the caller's variables reach the child, and a library path goes in front of the inherited one")
    void environmentReachesTheChild() throws Exception {
        ProcessRunner.Running running = start(List.of("/bin/sh", "-c",
                "printf '%s|%s' \"$LUMEN_TEST_VALUE\" \"$LD_LIBRARY_PATH\""),
                Map.of("LUMEN_TEST_VALUE", "it arrived", "LD_LIBRARY_PATH", "/opt/lumen-test/lib"),
                Optional.empty());
        assertEquals(Optional.of(0), running.waitFor(10_000));
        String[] parts = running.stdout().split("\\|", -1);
        assertEquals("it arrived", parts[0]);
        assertTrue(parts[1].startsWith("/opt/lumen-test/lib"), parts[1]);
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("the child runs in the directory it was given")
    void workingDirectory() throws Exception {
        ProcessRunner.Running running = start(List.of("/bin/pwd", "-P"), Map.of(), Optional.empty());
        assertEquals(Optional.of(0), running.waitFor(10_000));
        assertEquals(directory.toRealPath().toString(), running.stdout().strip());
    }

    @Test
    @DisplayName("search paths are prepended, other variables replaced, and Windows ignores the case of PATH")
    void mergeEnvironment() {
        Map<String, String> posix = new HashMap<>(Map.of("LD_LIBRARY_PATH", "/usr/lib", "DYLD_LIBRARY_PATH", "/a",
                "PATH", "/bin", "HOME", "/home/old"));
        SystemProcessRunner.mergeEnvironment(posix, Map.of("LD_LIBRARY_PATH", "/opt/x", "DYLD_LIBRARY_PATH", "/opt/y",
                "PATH", "/opt/bin", "HOME", "/home/new", "NEW", "v"), ":", false);
        assertEquals("/opt/x:/usr/lib", posix.get("LD_LIBRARY_PATH"));
        assertEquals("/opt/y:/a", posix.get("DYLD_LIBRARY_PATH"));
        assertEquals("/opt/bin:/bin", posix.get("PATH"));
        assertEquals("/home/new", posix.get("HOME"));
        assertEquals("v", posix.get("NEW"));

        Map<String, String> unset = new HashMap<>();
        SystemProcessRunner.mergeEnvironment(unset, Map.of("LD_LIBRARY_PATH", "/opt/x"), ":", false);
        assertEquals("/opt/x", unset.get("LD_LIBRARY_PATH"), "nothing inherited: the caller's value alone");

        // On Windows PATH is still merged, case-blind, for finding programs. It is not how a runtime's DLLs are put
        // first: Windows searches System32 before PATH (Issue #526), so sherpa-onnx's go beside its programs and its
        // programs get no PATH from Lumen at all (SherpaKokoroSynthesizerTest.libraryEnvironment).
        Map<String, String> windows = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        windows.put("Path", "C:\\Windows\\System32");
        SystemProcessRunner.mergeEnvironment(windows, Map.of("PATH", "C:\\tools\\bin"), ";", true);
        assertEquals("C:\\tools\\bin;C:\\Windows\\System32", windows.get("path"));
        assertFalse(SystemProcessRunner.isSearchPath("LD_LIBRARY_PATH", true), "Windows has no LD_LIBRARY_PATH");
    }

    @Test
    @DisplayName("the tail buffer keeps the newest bytes in order, however the writes are cut")
    void tailBuffer() {
        SystemProcessRunner.TailBuffer buffer = new SystemProcessRunner.TailBuffer(8);
        buffer.append("abc".getBytes(StandardCharsets.UTF_8), 3);
        assertEquals("abc", buffer.text());
        buffer.append("defgh".getBytes(StandardCharsets.UTF_8), 5);
        assertEquals("abcdefgh", buffer.text());
        buffer.append("ij".getBytes(StandardCharsets.UTF_8), 2);
        assertEquals("cdefghij", buffer.text());
        buffer.append("0123456789XYZ".getBytes(StandardCharsets.UTF_8), 13);
        assertEquals("6789XYZ".length() + 1, buffer.text().length());
        assertEquals("56789XYZ", buffer.text());
    }

    @Test
    @DisplayName("the head buffer keeps the first bytes however much is written after them")
    void headBuffer() {
        SystemProcessRunner.HeadBuffer buffer = new SystemProcessRunner.HeadBuffer(8);
        buffer.append("abc".getBytes(StandardCharsets.UTF_8), 3);
        assertEquals("abc", buffer.text());
        buffer.append("defghij".getBytes(StandardCharsets.UTF_8), 7);
        assertEquals("abcdefgh", buffer.text());
        buffer.append("later".getBytes(StandardCharsets.UTF_8), 5);
        assertEquals("abcdefgh", buffer.text(), "a long evening of request logs cannot push the start out");
    }
}
