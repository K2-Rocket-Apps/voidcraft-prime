package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #148: every string the console style module can ask for exists, the same discipline
 * {@code LockLangKeysTest} applies to the lock indicator. A missing lang key does not fail; it
 * renders as the key itself, which is the one failure mode a rendered screenshot cannot catch.
 */
class ConsoleLangKeysTest {

    private static JsonObject lang() throws IOException {
        try (InputStream stream =
                ConsoleLangKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    @DisplayName("every console state's colour-safe cue has a string")
    void everyCueHasAString() throws IOException {
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (ConsoleState state : ConsoleState.values()) {
            String key = ConsolePalette.cueKey(state);
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "cue keys with no string: " + missing);
    }

    @Test
    @DisplayName("the generic label:value composition keys have a string")
    void labelValueKeyHasAString() throws IOException {
        JsonObject lang = lang();
        assertTrue(lang.has("voidcraft.console.label_value"));
        assertTrue(lang.has("voidcraft.console.label_value_plain"));
    }

    @Test
    @DisplayName("every reactor mode, alarm level, and helm status this issue moved to a key has one")
    void everyMigratedEnumValueHasAString() throws IOException {
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (String key : new String[] {
            "voidcraft.engineering.mode.running",
            "voidcraft.engineering.mode.shutting_down",
            "voidcraft.engineering.mode.shutdown",
            "voidcraft.engineering.mode.scrammed",
            "voidcraft.engineering.mode.restarting",
            "voidcraft.engineering.alarm.nominal",
            "voidcraft.engineering.alarm.warning",
            "voidcraft.engineering.alarm.critical",
            "voidcraft.engineering.alarm.damaging",
            "voidcraft.engineering.watts",
            "voidcraft.bridge.ship_condition",
            "voidcraft.helm.status.idle",
            "voidcraft.helm.status.under_control",
            "voidcraft.helm.status.e_stop",
            "voidcraft.helm.status.achieved",
            "voidcraft.helm.status.infeasible",
            "voidcraft.helm.status.power_starved",
            "voidcraft.helm.status.allocator_failed",
            "voidcraft.helm.status.disconnected",
            "voidcraft.helm.status.unloaded",
            "voidcraft.helm.velocity_line",
            "voidcraft.helm.actuators_line",
            "voidcraft.helm.degraded",
        }) {
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "lang keys with no string: " + missing);
    }
}
