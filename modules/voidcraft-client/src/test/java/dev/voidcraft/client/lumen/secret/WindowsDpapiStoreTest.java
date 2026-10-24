package dev.voidcraft.client.lumen.secret;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: DPAPI protects the key for the current user; only the protected blob is ever written down. */
class WindowsDpapiStoreTest {

    private static final Path POWERSHELL = Path.of("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe");
    private static final String BLOB = "AQAAANCMnd8BFdERjHoAwE/Cl+sBAAAA";

    @TempDir
    Path data;

    @Test
    @DisplayName("write pipes the secret to a fixed encoded script and stores only the blob it returns")
    void write() throws Exception {
        String secret = "AIzaSyD-\"key\" with 'quotes' & $vars";
        RecordingRunner runner = new RecordingRunner().answer(0, BLOB + "\r\n", "");
        WindowsDpapiStore store = new WindowsDpapiStore(runner, POWERSHELL, data);
        assertTrue(store.write("gemini", secret));
        List<String> command = runner.started.get(0).command();
        assertEquals(List.of(POWERSHELL.toString(), "-NoLogo", "-NoProfile", "-NonInteractive", "-EncodedCommand"),
                command.subList(0, 5));
        String script = new String(Base64.getDecoder().decode(command.get(5)), StandardCharsets.UTF_16LE);
        assertEquals(WindowsDpapiStore.protectScript(), script);
        assertTrue(script.contains("ProtectedData]::Protect") && script.contains("CurrentUser"));
        assertEquals(secret, runner.lastStdin());
        runner.assertNeverOnACommandLine(secret);
        Path file = data.resolve("secrets").resolve("gemini.dpapi");
        assertEquals(BLOB + "\n", Files.readString(file));
        assertFalse(Files.readString(file).contains("AIzaSyD"), "the file holds the blob, not the key");
        assertFalse(Files.exists(data.resolve("secrets").resolve("gemini.dpapi.tmp")));
    }

    @Test
    @DisplayName("read pipes the stored blob to the unprotecting script and returns what it prints")
    void read() throws Exception {
        Files.createDirectories(data.resolve("secrets"));
        Files.writeString(data.resolve("secrets").resolve("gemini.dpapi"), BLOB + "\n");
        RecordingRunner runner = new RecordingRunner().answer(0, "AIzaSyD-key", "");
        WindowsDpapiStore store = new WindowsDpapiStore(runner, POWERSHELL, data);
        assertEquals(Optional.of("AIzaSyD-key"), store.read("gemini"));
        assertEquals(BLOB, runner.lastStdin());
        String script = new String(Base64.getDecoder().decode(runner.started.get(0).command().get(5)),
                StandardCharsets.UTF_16LE);
        assertEquals(WindowsDpapiStore.unprotectScript(), script);
        assertEquals(Optional.empty(), store.read("openrouter"), "no file, no process");
        assertEquals(1, runner.started.size());
    }

    @Test
    @DisplayName("a failed or malformed protection writes nothing; a tampered file is not even sent to PowerShell")
    void failures() throws Exception {
        WindowsDpapiStore failing = new WindowsDpapiStore(new RecordingRunner().answer(1, "", "Exception calling"
                + " \"Protect\""), POWERSHELL, data);
        assertFalse(failing.write("gemini", "key"));
        WindowsDpapiStore garbled = new WindowsDpapiStore(new RecordingRunner().answer(0, "not base64!", ""),
                POWERSHELL, data);
        assertFalse(garbled.write("gemini", "key"));
        assertFalse(Files.exists(data.resolve("secrets").resolve("gemini.dpapi")));
        Files.createDirectories(data.resolve("secrets"));
        Files.writeString(data.resolve("secrets").resolve("gemini.dpapi"), "$(Invoke-Evil)");
        RecordingRunner untouched = new RecordingRunner();
        assertEquals(Optional.empty(), new WindowsDpapiStore(untouched, POWERSHELL, data).read("gemini"));
        assertTrue(untouched.started.isEmpty());
    }

    @Test
    @DisplayName("delete removes the blob; PowerShell is found under SystemRoot, never on PATH")
    void deleteAndLocate() throws Exception {
        Files.createDirectories(data.resolve("secrets"));
        Files.writeString(data.resolve("secrets").resolve("gemini.dpapi"), BLOB);
        WindowsDpapiStore store = new WindowsDpapiStore(new RecordingRunner(), POWERSHELL, data);
        assertTrue(store.delete("gemini"));
        assertFalse(Files.exists(data.resolve("secrets").resolve("gemini.dpapi")));
        assertTrue(store.delete("gemini"), "deleting what is not there succeeds");
        assertEquals(Optional.of(Path.of("C:\\Windows", "System32", "WindowsPowerShell", "v1.0", "powershell.exe")),
                WindowsDpapiStore.systemPowerShell(Map.of("SystemRoot", "C:\\Windows", "PATH", "C:\\evil")));
        assertEquals(Optional.empty(), WindowsDpapiStore.systemPowerShell(Map.of("PATH", "C:\\evil")));
    }
}
