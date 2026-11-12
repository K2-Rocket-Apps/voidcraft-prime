package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeProcess;
import dev.voidcraft.client.lumen.voice.VoiceFakes.FakeRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #526: sherpa-onnx's version program tells which ONNX Runtime its programs really load. */
class SherpaRuntimeCheckTest {

    /** What the 2.0.0 Windows build printed with its own onnxruntime.dll beside it, 2026-10-24. */
    private static final String OWN = "sherpa-onnx version : 2.0.0\nsherpa-onnx Git SHA1: 8abb7c8f\n"
            + "sherpa-onnx Git date: Fri Oct 23 12:32:33 2026\nonnxruntime version : 1.28.2\n";

    /** And with it only on PATH, so that Windows loaded Windows ML's from System32: exit 0 all the same. */
    private static final String SYSTEM32 = OWN.replace("1.28.2", "1.17.1");

    private static final Path PROGRAM = Path.of("/opt/sherpa/bin/sherpa-onnx-version");
    private static final Path WORK = Path.of("/tmp/lumen");

    @Test
    @DisplayName("its report is read for both versions, and only an ONNX Runtime with API 28 passes")
    void parse() {
        assertEquals(new SherpaRuntimeCheck.Versions("2.0.0", "1.28.2"), SherpaRuntimeCheck.parse(OWN).orElseThrow());
        assertTrue(SherpaRuntimeCheck.parse("sherpa-onnx version : 2.0.0\n").isEmpty());
        assertTrue(SherpaRuntimeCheck.compatible("1.28.2"));
        assertTrue(SherpaRuntimeCheck.compatible("1.30.0"));
        assertTrue(SherpaRuntimeCheck.compatible("2.0.0"));
        assertFalse(SherpaRuntimeCheck.compatible("1.17.1"));
        assertFalse(SherpaRuntimeCheck.compatible("1.27.9"));
        assertFalse(SherpaRuntimeCheck.compatible("unknown"));
    }

    @Test
    @DisplayName("run with the libraries' environment, its own ONNX Runtime passes and System32's is refused")
    void run() throws Exception {
        FakeRunner own = new FakeRunner(spec -> FakeProcess.exited(0, OWN, ""));
        SherpaRuntimeCheck.Versions versions = SherpaRuntimeCheck.run(own, PROGRAM, WORK,
                Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib"), CancelToken.NONE);
        assertEquals("1.28.2", versions.onnxRuntime());
        assertEquals(List.of(PROGRAM.toString()), own.started.get(0).command());
        assertEquals(WORK, own.started.get(0).workingDirectory());
        assertEquals(Map.of("LD_LIBRARY_PATH", "/opt/sherpa/lib"), own.started.get(0).environment());

        FakeRunner system32 = new FakeRunner(spec -> FakeProcess.exited(0, SYSTEM32, ""));
        VoiceProblem.IncompatibleRuntimeException refused = assertThrows(
                VoiceProblem.IncompatibleRuntimeException.class, () -> SherpaRuntimeCheck.run(system32, PROGRAM, WORK,
                        Map.of(), CancelToken.NONE));
        assertEquals("1.17.1", refused.loaded());

        FakeRunner crashed = new FakeRunner(spec -> FakeProcess.exited(0xC0000135, "", ""));
        SherpaProcess.ProgramFailedException failed = assertThrows(SherpaProcess.ProgramFailedException.class,
                () -> SherpaRuntimeCheck.run(crashed, PROGRAM, WORK, Map.of(), CancelToken.NONE));
        assertEquals(0xC0000135, failed.exitCode());

        FakeRunner silent = new FakeRunner(spec -> FakeProcess.exited(0, "usage\n", ""));
        IOException empty = assertThrows(IOException.class, () -> SherpaRuntimeCheck.run(silent, PROGRAM, WORK,
                Map.of(), CancelToken.NONE));
        assertTrue(empty.getMessage().contains("printed no versions"), empty.getMessage());
    }
}
