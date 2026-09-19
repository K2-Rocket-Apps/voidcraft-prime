package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #156: the Tactical point-defense line is drawn from translation keys, and a missing key does
 * not fail loudly — Minecraft draws the raw key on a live console. Nothing else checks a HUD key
 * against the language file, so this pins the ones this readout uses: a word for every headline the
 * presentation can produce, and a line format with exactly the arguments {@code ScienceHud} passes.
 */
class PointDefenseLangKeysTest {

    private static final Pattern ENTRY = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private static Map<String, String> lang() throws IOException {
        try (InputStream in = PointDefenseLangKeysTest.class
                .getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(in, "the voidcraft language file must be on the classpath");
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> entries = new HashMap<>();
            Matcher matcher = ENTRY.matcher(json);
            while (matcher.find()) {
                entries.put(matcher.group(1), matcher.group(2));
            }
            return entries;
        }
    }

    @Test
    @DisplayName("every headline the presentation can produce has a word in the language file")
    void everyHeadlineHasAWord() throws IOException {
        Map<String, String> lang = lang();

        for (ScienceHudPresentation.PointDefenseRow.Headline headline
                : ScienceHudPresentation.PointDefenseRow.Headline.values()) {
            String key = "voidcraft.pointdefense.headline." + headline.name().toLowerCase(Locale.ROOT);
            assertTrue(lang.containsKey(key), "missing translation key " + key);
            assertTrue(!lang.get(key).isBlank(), key + " must not be blank");
        }
    }

    @Test
    @DisplayName("the line format takes the five arguments the HUD passes: headline, mounts, auto, manual, off")
    void theLineFormatTakesTheFiveArgumentsTheHudPasses() throws IOException {
        String format = lang().get("voidcraft.pointdefense.line");

        assertNotNull(format, "missing translation key voidcraft.pointdefense.line");
        int placeholders = 0;
        Matcher matcher = Pattern.compile("%s").matcher(format);
        while (matcher.find()) {
            placeholders++;
        }
        assertEquals(5, placeholders, "ScienceHud passes five arguments to " + format);
    }
}
