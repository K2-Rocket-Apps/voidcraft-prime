package dev.voidcraft.client.lumen.secret;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: the Keychain is given the secret through security -i's standard input, quoted for its parser. */
class MacKeychainStoreTest {

    private static final String SECURITY = Path.of("/usr/bin/security").toString();
    private static final List<String> AWKWARD = List.of("AIzaSyD-plain_key0123456789",
            "sk-or-v1-\"quoted\" and spaced", "back\\slash\\\\double", "'single' $dollar `tick` ;semi|pipe&",
            "trailing backslash\\", "\"", " leading and trailing ");

    @Test
    @DisplayName("write sends one quoted add-generic-password line to security -i, never the secret in argv")
    void writeUsesInteractiveStdin() {
        for (String secret : AWKWARD) {
            RecordingRunner runner = new RecordingRunner().answer(0, "", "");
            MacKeychainStore store = new MacKeychainStore(runner);
            assertTrue(store.write("gemini", secret), secret);
            assertEquals(List.of(SECURITY, "-i"), runner.started.get(0).command());
            runner.assertNeverOnACommandLine(secret);
            String line = runner.lastStdin();
            assertTrue(line.endsWith("\n"), "security drops a last line with no newline");
            assertEquals(1, line.chars().filter(c -> c == '\n').count(), "exactly one command");
            assertEquals(List.of("add-generic-password", "-U", "-s", "voidcraft-lumen", "-a", "gemini", "-w", secret),
                    splitLine(line.substring(0, line.length() - 1)), "security parses back the exact secret");
        }
    }

    @Test
    @DisplayName("a failed add is reported as false, by exit status or by security's own 'returned' line")
    void writeFailures() {
        RecordingRunner runner = new RecordingRunner().answer(1, "", "").answer(0, "",
                "add-generic-password: returned 45\n");
        MacKeychainStore store = new MacKeychainStore(runner);
        assertFalse(store.write("gemini", "key"));
        assertFalse(store.write("gemini", "key"));
    }

    @Test
    @DisplayName("a line too long for security's 4,095-byte buffer is refused, not split into two commands")
    void overlongLineRefused() {
        RecordingRunner runner = new RecordingRunner();
        MacKeychainStore store = new MacKeychainStore(runner);
        String secret = "\"".repeat(Secrets.MAX_SECRET_CHARS);
        assertFalse(store.write("gemini", secret));
        assertTrue(runner.started.isEmpty(), "nothing was run");
    }

    @Test
    @DisplayName("read asks find-generic-password -w and returns the password without its newline")
    void read() {
        RecordingRunner runner = new RecordingRunner().answer(0, "AIzaSyD-key\n", "").answer(44, "",
                "security: SecKeychainSearchCopyNext: The specified item could not be found in the keychain.\n");
        MacKeychainStore store = new MacKeychainStore(runner);
        assertEquals(Optional.of("AIzaSyD-key"), store.read("gemini"));
        assertEquals(List.of(SECURITY, "find-generic-password", "-s", "voidcraft-lumen", "-a", "gemini",
                "-w"), runner.started.get(0).command());
        assertTrue(runner.started.get(0).stdin().isEmpty());
        assertEquals(Optional.empty(), store.read("gemini"), "errSecItemNotFound is no secret");
    }

    @Test
    @DisplayName("delete succeeds when the item is gone, whether it was there or not")
    void delete() {
        RecordingRunner runner = new RecordingRunner().answer(0, "", "").answer(44, "", "").answer(51, "", "denied");
        MacKeychainStore store = new MacKeychainStore(runner);
        assertTrue(store.delete("openrouter"));
        assertTrue(store.delete("openrouter"));
        assertFalse(store.delete("openrouter"));
        assertEquals(List.of(SECURITY, "delete-generic-password", "-s", "voidcraft-lumen", "-a",
                "openrouter"), runner.started.get(0).command());
    }

    @Test
    @DisplayName("a refused secret or account is named in the message, the secret's text never")
    void validationNeverEchoes() {
        MacKeychainStore store = new MacKeychainStore(new RecordingRunner());
        IllegalArgumentException newline = assertThrows(IllegalArgumentException.class,
                () -> store.write("gemini", "first-half\nsecond-half"));
        assertFalse(newline.getMessage().contains("first-half") || newline.getMessage().contains("second-half"));
        IllegalArgumentException unicode = assertThrows(IllegalArgumentException.class,
                () -> store.write("gemini", "clé-secrète"));
        assertFalse(unicode.getMessage().contains("cl"));
        assertThrows(IllegalArgumentException.class, () -> store.write("gemini", ""));
        assertThrows(IllegalArgumentException.class, () -> store.read("Gemini"));
        assertThrows(IllegalArgumentException.class, () -> store.read("a b"));
        assertThrows(IllegalArgumentException.class, () -> store.read("x".repeat(33)));
        assertFalse(store.describe().isBlank());
    }

    /**
     * Apple's {@code split_line} from {@code SecurityTool/macOS/security.c}, ported state for state: what
     * {@code security -i} makes of a line.
     */
    static List<String> splitLine(String line) {
        List<String> args = new ArrayList<>();
        StringBuilder current = null;
        int state = 0;
        final int skipWs = 0;
        final int readArg = 1;
        final int readArgEscaped = 2;
        final int quotedArg = 3;
        final int quotedArgEscaped = 4;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (state == skipWs) {
                if (Character.isWhitespace(c)) {
                    continue;
                }
                if (c == '"' || c == '\'') {
                    quote = c;
                    state = quotedArg;
                    current = new StringBuilder();
                    continue;
                }
                state = readArg;
                current = new StringBuilder();
            }
            if (state == readArg) {
                if (c == '\\') {
                    state = readArgEscaped;
                    continue;
                } else if (Character.isWhitespace(c)) {
                    args.add(current.toString());
                    state = skipWs;
                } else {
                    current.append(c);
                }
            }
            if (state == quotedArg) {
                if (c == '\\') {
                    state = quotedArgEscaped;
                    continue;
                }
                if (c == quote) {
                    args.add(current.toString());
                    state = skipWs;
                } else {
                    current.append(c);
                }
            }
            if (state == readArgEscaped) {
                current.append(c);
                state = readArg;
            }
            if (state == quotedArgEscaped) {
                current.append(c);
                state = quotedArg;
            }
        }
        if (state != skipWs) {
            args.add(current.toString());
        }
        return args;
    }

    @Test
    @DisplayName("the parser port behaves as the C does on its own edge cases")
    void parserPort() {
        assertEquals(List.of("a", "b c", "d\"e", "f"), splitLine("a \"b c\" \"d\\\"e\" f"));
        assertEquals(List.of("x y"), splitLine("x\\ y"));
        assertEquals(List.of("'q'"), splitLine("\"'q'\""));
    }
}
