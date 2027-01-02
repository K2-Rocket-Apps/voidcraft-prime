package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.sensor.ScanFocusReadout;
import dev.voidcraft.model.targeting.HullArea;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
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
                    + "/sensor/ScienceHud.java",
            // Issue #163's Tactical console, on the same terms: the screen, the panel that decides
            // what it draws, and the surface that draws it.
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalConsoleScreen.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalConsolePanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalConsoleSurface.java",
            // Issue #162's redesign adds the pure presentation the panel draws from.
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalConsolePresentation.java",
            // ADR-0063 D13's shield colour control, on the same terms.
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/ShieldColourControl.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/ScienceConsoleScreen.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/CaptainConsoleScreen.java",
            // The Captain's second console, which draws the same display in the holo consoles' look.
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/CaptainHoloScreen.java",
            // ADR-0061's whole-ship systems display: the view that draws the schematic, and the pure
            // presentation it and the Captain's screen draw from.
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/ShipSchematicView.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/schematic/SystemsDisplayPresentation.java",
            // The redesigned display's modes, status chips and pinned alerts, on the same terms.
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/schematic/SystemsDisplayMode.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/schematic/SystemsDisplayChips.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/schematic/SystemsDisplayCallouts.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/DamageControlConsoleScreen.java",
            // The external viewport's readout, once ADR-0062 moved its speed line to a key.
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/BridgeViewportScreen.java",
            // Issue #166's Helm console redesign, on the same terms: the screen, the panel that
            // decides what it draws, the surface that draws it, and the pure presentation it draws
            // from.
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/HelmConsolePanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/HelmConsoleSurface.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/helm/HelmConsolePresentation.java",
            // Issue #164's tactical plot: the panel that decides what it draws and the surface that draws it.
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/sensor/ContactPlotPanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/sensor/ContactPlotSurface.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/sensor/ContactPlotPaging.java",
            // Issue #272's Banks page (ADR-0071): the pure presentation, the panel that places it and the
            // keys that command it.
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalBanksPresentation.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalBanksPanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalBanksControls.java",
            // ... and the view selector's pages, whose names are the selector key's labels.
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalPage.java",
            // Issue #276's Tractor page: the pure presentation, the panel that places it and its keys.
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalTractorPresentation.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalTractorPanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalTractorControls.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/HelmFlightHud.java");

    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern TRANSLATION_KEY = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$");
    private static final Pattern FORMAT_SPEC = Pattern.compile("^%[-+0-9.]*[a-zA-Z]$");
    private static final Pattern LETTERLESS_GLUE = Pattern.compile("^[^A-Za-z0-9]{0,2}$");

    // keyOf(prefix, constant) builds a full key by appending the enum constant's own name to a
    // namespace prefix (see ScienceHud); the prefix is never a complete key on its own, so it is
    // checked against the lang file as a namespace instead of an exact key.
    private static final Pattern KEY_PREFIX_ARGUMENT = Pattern.compile("keyOf\\(\\s*\"([a-z][a-z0-9_.]*)\"");

    // A null-check message names a parameter to whoever broke the call; no player ever sees one,
    // and demanding a translation key for it would be asking for a lang entry that means nothing
    // in any language. The message argument is removed before the scan rather than exempted after
    // it, so a literal that also appears somewhere player-visible is still caught there.
    private static final Pattern NULL_CHECK_MESSAGE =
            Pattern.compile("(requireNonNull\\([^\"\\n]*,\\s*)\"(?:[^\"\\\\]|\\\\.)*\"");

    @Test
    @DisplayName("no migrated screen carries a raw player-visible string literal")
    void noHardcodedLiteralRemains() throws IOException {
        for (String relative : MIGRATED_SCREENS) {
            String source = withoutNullCheckMessages(Files.readString(repoRoot().resolve(relative)));
            if (relative.endsWith("/ScienceConsoleScreen.java")) {
                source = checkFocusKeys(source, lang());
            }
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

    // Only consume the actual key fragments in the focus expressions. A bare copy in a
    // player-visible string elsewhere must still fail the ordinary literal scan.
    private static String checkFocusKeys(String source, JsonObject lang) {
        String prefix = "voidcraft.science.focus.";
        Matcher regions = Pattern.compile("String\\[\\] REGIONS\\s*=\\s*\\{([^}]*)}").matcher(source);
        assertTrue(regions.find(), "missing focus regions");
        String[] names = regions.group(1).split(",");
        assertTrue(names.length == HullArea.values().length + 1, "one focus key per region and AUTO");
        for (String name : names) {
            Matcher fragment = STRING_LITERAL.matcher(name.strip());
            assertTrue(fragment.matches(), name);
            String key = prefix + fragment.group(1);
            assertTrue(lang.has(key), key);
            assertTrue(lang.has(key + ".tooltip"), key + ".tooltip");
        }
        for (ScanFocusReadout.Phase phase : ScanFocusReadout.Phase.values()) {
            String key = prefix + phase.name().toLowerCase(java.util.Locale.ROOT);
            assertTrue(lang.has(key), key);
        }
        return regions.replaceFirst("")
                .replace("\"voidcraft.science.focus.\" + REGIONS[index]", "")
                .replace("Component.translatable(key + \".tooltip\")", "")
                .replace("Component.translatable(\"voidcraft.science.focus.\" + phase,", "")
                .replace("Component.translatable(\"voidcraft.science.focus.\" + region)", "");
    }

    @Test
    @DisplayName("every dotted-key-shaped literal in a migrated screen actually resolves in en_us.json")
    void everyKeyShapedLiteralExistsInLangFile() throws IOException {
        JsonObject lang = lang();
        for (String relative : MIGRATED_SCREENS) {
            String source = Files.readString(repoRoot().resolve(relative));
            List<String> prefixes = new ArrayList<>();
            Matcher prefixMatcher = KEY_PREFIX_ARGUMENT.matcher(source);
            while (prefixMatcher.find()) {
                prefixes.add(prefixMatcher.group(1));
            }

            List<String> missing = new ArrayList<>();
            Matcher matcher = STRING_LITERAL.matcher(source);
            while (matcher.find()) {
                String literal = matcher.group(1);
                if (!TRANSLATION_KEY.matcher(literal).matches() || lang.has(literal)) {
                    continue;
                }
                if (prefixes.contains(literal) && hasAnyKeyUnder(lang, literal)) {
                    continue;
                }
                missing.add(literal);
            }
            assertTrue(missing.isEmpty(), relative + " uses key(s) with no string in en_us.json: " + missing);
        }
    }

    /** The Tactical console's own files, which Issue #162 requires to carry no palette constant. */
    private static final List<String> TACTICAL_CONSOLE = List.of(
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalConsoleScreen.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalConsolePanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalConsoleSurface.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalConsolePresentation.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalBanksPanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalBanksControls.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalBanksPresentation.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalTractorPanel.java",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
                    + "/bridge/TacticalTractorControls.java",
            "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/TacticalTractorPresentation.java");

    private static final Pattern ARGB_LITERAL = Pattern.compile("0x[0-9A-Fa-f]{6,8}");

    @Test
    @DisplayName("the Tactical console declares no colour of its own: every hue comes from the shared module")
    void tacticalConsoleHasNoLocalPalette() throws IOException {
        for (String relative : TACTICAL_CONSOLE) {
            String source = Files.readString(repoRoot().resolve(relative));
            Matcher matcher = ARGB_LITERAL.matcher(source);
            List<String> colours = new ArrayList<>();
            while (matcher.find()) {
                colours.add(matcher.group());
            }
            assertTrue(colours.isEmpty(), relative + " declares its own colour(s): " + colours);
        }
    }

    /** Strips {@code requireNonNull(x, "x")} messages, which are for a programmer, not a player. */
    private static String withoutNullCheckMessages(String source) {
        return NULL_CHECK_MESSAGE.matcher(source).replaceAll("$1\"\"");
    }

    private static boolean hasAnyKeyUnder(JsonObject lang, String prefix) {
        String namespace = prefix + ".";
        return lang.keySet().stream().anyMatch(key -> key.startsWith(namespace));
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

    private static JsonObject lang() throws IOException {
        try (InputStream stream =
                ConsoleScreenLiteralsTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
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
