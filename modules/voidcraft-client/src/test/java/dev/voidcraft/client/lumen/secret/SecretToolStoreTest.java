package dev.voidcraft.client.lumen.secret;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: secret-tool is given the secret alone on standard input and reads it to its end. */
class SecretToolStoreTest {

    private static final Path TOOL = Path.of("/usr/bin/secret-tool");

    @Test
    @DisplayName("store gets the secret alone on standard input, with no newline, and never in argv")
    void write() {
        String secret = "sk-or-v1-0123456789abcdef \"and\" $more";
        RecordingRunner runner = new RecordingRunner().answer(0, "", "");
        assertTrue(new SecretToolStore(runner, TOOL).write("openrouter", secret));
        assertEquals(List.of("/usr/bin/secret-tool", "store", "--label", "Voidcraft Lumen (openrouter)", "service",
                "voidcraft-lumen", "account", "openrouter"), runner.started.get(0).command());
        assertEquals(secret, runner.lastStdin(), "read_password_stdin keeps every byte, so nothing is added");
        runner.assertNeverOnACommandLine(secret);
        assertFalse(new SecretToolStore(new RecordingRunner().answer(1, "",
                "secret-tool: Cannot autolaunch D-Bus without X11 $DISPLAY"), TOOL).write("openrouter", secret));
    }

    @Test
    @DisplayName("lookup returns what secret-tool printed; a miss or an error is no secret")
    void read() {
        RecordingRunner runner = new RecordingRunner().answer(0, "AIzaSyD-key", "").answer(1, "", "");
        SecretToolStore store = new SecretToolStore(runner, TOOL);
        assertEquals(Optional.of("AIzaSyD-key"), store.read("gemini"));
        assertEquals(List.of("/usr/bin/secret-tool", "lookup", "service", "voidcraft-lumen", "account", "gemini"),
                runner.started.get(0).command());
        assertEquals(Optional.empty(), store.read("gemini"));
    }

    @Test
    @DisplayName("clear's exit 1 with no message means there was nothing to delete; with a message it failed")
    void delete() {
        RecordingRunner runner = new RecordingRunner().answer(0, "", "").answer(1, "", "")
                .answer(1, "", "secret-tool: The name org.freedesktop.secrets was not provided");
        SecretToolStore store = new SecretToolStore(runner, TOOL);
        assertTrue(store.delete("gemini"));
        assertTrue(store.delete("gemini"));
        assertFalse(store.delete("gemini"));
        assertEquals(List.of("/usr/bin/secret-tool", "clear", "service", "voidcraft-lumen", "account", "gemini"),
                runner.started.get(0).command());
    }
}
