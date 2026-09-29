package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.CrewDoorSystem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A door's answer to a crew member is drawn on their action bar from a translation key, and a missing key
 * does not fail loudly: Minecraft draws the raw key. So every notice has a line, and the two that name a
 * pressure take it as their one argument (Issue #279, ADR-0049 D8).
 */
class CrewDoorHookTest {

    private static final Pattern ENTRY = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private static Map<String, String> lang() throws IOException {
        try (InputStream in = CrewDoorHookTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(in, "the voidcraft language file must be on the classpath");
            Map<String, String> entries = new HashMap<>();
            Matcher matcher = ENTRY.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            while (matcher.find()) {
                entries.put(matcher.group(1), matcher.group(2));
            }
            return entries;
        }
    }

    @Test
    @DisplayName("every door notice has a line, and the sealed ones name the pressure")
    void everyNoticeHasALine() throws IOException {
        Map<String, String> lang = lang();
        for (CrewDoorSystem.NoticeKind kind : CrewDoorSystem.NoticeKind.values()) {
            String key = CrewDoorHook.translationKey(kind);
            assertTrue(lang.containsKey(key), "missing translation key " + key);
            assertFalse(lang.get(key).isBlank(), key + " must not be blank");
            boolean namesPressure = kind == CrewDoorSystem.NoticeKind.SEALED_VACUUM
                    || kind == CrewDoorSystem.NoticeKind.SEALED_PRESSURE;
            assertTrue(lang.get(key).contains("%s") == namesPressure, key + ": " + lang.get(key));
        }
    }
}
