package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #148: every player-visible string on the screens this issue migrated is a translation key,
 * not a literal baked into the source. A missing lang key still fails loudly — it renders as the
 * key itself, as {@code voidcraft-client}'s own {@code ConsoleLangKeysTest} guards — but a literal
 * never would, which is exactly why this has to read the source rather than a rendered frame.
 *
 * <p>A quoted literal is allowed only when it is a dotted lowercase translation key (like {@code
 * "voidcraft.engineering.heat"}), a {@link java.util.Formatter} conversion (like {@code "%.1f"}),
 * or plain layout glue with no letters in it (a separating space, a comma). Anything else that
 * reaches a quoted literal in these files is exactly the kind of shouted constant Issue #19 left
 * behind — {@code "NO SIGNAL"}, {@code "Mode: "}, {@code "SATURATED"} — that this issue removed.
 */
class ConsoleScreenLiteralsTest {

    private static final List<String> MIGRATED_SCREENS = List.of(
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/EngineeringConsoleScreen.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/HelmConsoleScreen.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/sensor/ScienceHud.java");

    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern TRANSLATION_KEY = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$");
    private static final Pattern FORMAT_SPEC = Pattern.compile("^%[-+0-9.]*[a-zA-Z]$");
    private static final Pattern LETTERLESS_GLUE = Pattern.compile("^[^A-Za-z0-9]{0,2}$");

    @Test
    @DisplayName("no migrated screen carries a raw player-visible string literal")
    void noHardcodedLiteralRemains() throws IOException {
        for (String relative : MIGRATED_SCREENS) {
            String source = Files.readString(repoRoot().resolve(relative));
            List<String> violations = new ArrayList<>();
            Matcher matcher = STRING_LITERAL.matcher(source);
            while (matcher.find()) {
                String literal = matcher.group(1);
                if (TRANSLATION_KEY.matcher(literal).matches()
                        || FORMAT_SPEC.matcher(literal).matches()
                        || LETTERLESS_GLUE.matcher(literal).matches()) {
                    continue;
                }
                violations.add(literal);
            }
            assertTrue(violations.isEmpty(), relative + " still carries hardcoded literal(s): " + violations);
        }
    }

    @Test
    @DisplayName("the per-screen colour ramp and status arrays Issue #148 removed do not come back")
    void noDuplicatedAlertColorOrLevelArrays() throws IOException {
        for (String relative : MIGRATED_SCREENS) {
            String source = Files.readString(repoRoot().resolve(relative));
            assertFalse(source.contains("private static int alertColor("),
                    relative + " must read AlertPalette rather than its own alertColor(int)");
            assertFalse(source.contains("private static final String[] ALERT_LEVELS"),
                    relative + " must not redeclare a private raw-string ALERT_LEVELS array");
        }
    }

    private static Path repoRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        for (int i = 0; i < 8 && candidate != null; i++) {
            if (Files.isRegularFile(candidate.resolve("settings.gradle"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException(
                "could not locate the repository root (settings.gradle) from " + Path.of("").toAbsolutePath());
    }
}
