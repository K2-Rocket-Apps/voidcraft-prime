package dev.voidcraft.client.lumen.secret;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.runtime.Platform;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: the OS store when its tool is there, the session otherwise; and no store ever leaks a secret. */
class CredentialStoresTest {

    @TempDir
    Path data;

    private static CredentialStores.FileProbe files(Set<String> executables, Set<String> existing) {
        return new CredentialStores.FileProbe() {
            @Override
            public boolean executable(Path path) {
                return executables.contains(path.toString());
            }

            @Override
            public boolean exists(Path path) {
                return existing.contains(path.toString());
            }
        };
    }

    private CredentialStore select(Platform.Os os, Map<String, String> environment, CredentialStores.FileProbe probe) {
        return CredentialStores.select(Optional.of(os), new RecordingRunner(), data, environment, probe);
    }

    @Test
    @DisplayName("macOS uses the Keychain when /usr/bin/security is there")
    void macos() {
        assertInstanceOf(MacKeychainStore.class, select(Platform.Os.MACOS, Map.of(),
                files(Set.of(Path.of("/usr/bin/security").toString()), Set.of())));
        assertInstanceOf(SessionCredentialStore.class, select(Platform.Os.MACOS, Map.of(), files(Set.of(), Set.of())));
    }

    @Test
    @DisplayName("Linux uses secret-tool from PATH only when a session bus exists to reach the keyring")
    void linux() {
        // The OS under test can differ from the host providing Path and File.pathSeparator.
        Path bin = data.resolve("usr/bin");
        Path runtime = data.resolve("run/user/1000");
        CredentialStores.FileProbe tool = files(Set.of(bin.resolve("secret-tool").toString()),
                Set.of(runtime.resolve("bus").toString()));
        String search = data.resolve("usr/local/bin") + File.pathSeparator + bin;
        assertInstanceOf(SecretToolStore.class, select(Platform.Os.LINUX,
                Map.of("PATH", search, "DBUS_SESSION_BUS_ADDRESS", "unix:path=/run/user/1000/bus"), tool));
        assertInstanceOf(SecretToolStore.class, select(Platform.Os.LINUX,
                Map.of("PATH", bin.toString(), "XDG_RUNTIME_DIR", runtime.toString()), tool));
        assertInstanceOf(SessionCredentialStore.class, select(Platform.Os.LINUX, Map.of("PATH", bin.toString()), tool),
                "no bus: a headless session");
        assertInstanceOf(SessionCredentialStore.class, select(Platform.Os.LINUX,
                Map.of("PATH", data.resolve("bin").toString(), "DBUS_SESSION_BUS_ADDRESS", "unix:abstract=x"), tool),
                "no secret-tool");
        String relative = "relative/bin" + File.pathSeparator + ".";
        assertEquals(Optional.empty(), CredentialStores.onPath("secret-tool", Map.of("PATH", relative),
                files(Set.of(Path.of("relative/bin/secret-tool").toString(), Path.of("./secret-tool").toString(),
                        "secret-tool"), Set.of())), "a relative PATH entry is never trusted");
    }

    @Test
    @DisplayName("Windows uses DPAPI through PowerShell under SystemRoot")
    void windows() {
        String powershell = Path.of("C:\\Windows", "System32", "WindowsPowerShell", "v1.0", "powershell.exe")
                .toString();
        assertInstanceOf(WindowsDpapiStore.class, select(Platform.Os.WINDOWS, Map.of("SystemRoot", "C:\\Windows"),
                files(Set.of(powershell), Set.of())));
        assertInstanceOf(SessionCredentialStore.class, select(Platform.Os.WINDOWS, Map.of(),
                files(Set.of(powershell), Set.of())));
    }

    @Test
    @DisplayName("an unknown operating system keeps keys for the session only")
    void unknown() {
        assertInstanceOf(SessionCredentialStore.class, CredentialStores.select(Optional.empty(), new RecordingRunner(),
                data, Map.of(), files(Set.of(), Set.of())));
    }

    @Test
    @DisplayName("the session store forgets nothing until the game closes, and never prints what it holds")
    void sessionStore() {
        CredentialStore session = CredentialStores.sessionOnly();
        assertTrue(session.write("gemini", "AIzaSyD-session-key"));
        assertEquals(Optional.of("AIzaSyD-session-key"), session.read("gemini"));
        assertFalse(session.toString().contains("AIzaSyD"));
        assertFalse(session.describe().contains("AIzaSyD"));
        assertTrue(session.delete("gemini"));
        assertEquals(Optional.empty(), session.read("gemini"));
    }

    @Test
    @DisplayName("across every OS store and every operation, no secret is ever on a command line or in a message")
    void noStoreLeaks() {
        String secret = "sk-proj-LEAKCHECK-0123456789-\"x\"-'y'-\\z";
        RecordingRunner runner = new RecordingRunner().answer(0, "", "").answer(0, secret + "\n", "")
                .answer(0, "", "").answer(0, "", "").answer(0, secret, "").answer(0, "", "")
                .answer(0, "QUJD", "").answer(0, secret, "");
        List<CredentialStore> stores = List.of(new MacKeychainStore(runner),
                new SecretToolStore(runner, Path.of("/usr/bin/secret-tool")),
                new WindowsDpapiStore(runner, Path.of("powershell.exe"), data));
        for (CredentialStore store : stores) {
            assertTrue(store.write("openai", secret), store.describe());
            assertEquals(Optional.of(secret), store.read("openai"), store.describe());
            store.delete("openai");
            assertFalse(store.describe().contains("LEAKCHECK"));
            assertFalse(store.toString().contains("LEAKCHECK"));
        }
        assertEquals(8, runner.started.size(), "Windows deletes the file itself, without a process");
        runner.assertNeverOnACommandLine(secret);
        runner.assertNeverOnACommandLine("LEAKCHECK");
    }
}
