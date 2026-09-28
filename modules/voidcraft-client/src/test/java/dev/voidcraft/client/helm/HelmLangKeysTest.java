package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #166: every key the Helm presentation can build from an enum has a string, so no value on
 * the console ever renders as its own key. Literal keys are checked from source by
 * {@code ConsoleScreenLiteralsTest}; this covers the ones {@link HelmConsolePresentation} builds
 * from an enum's own switch.
 */
class HelmLangKeysTest {

    private static JsonObject lang() throws IOException {
        try (InputStream stream =
                HelmLangKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    @DisplayName("every HelmStatus resolves to a distinct string")
    void everyHelmStatusHasAString() throws IOException {
        JsonObject lang = lang();
        Set<String> texts = new TreeSet<>();
        for (HelmStatus status : HelmStatus.values()) {
            String key = HelmConsolePresentation.statusText(status).key();
            assertTrue(lang.has(key), "HelmStatus." + status + " has no string for " + key);
            texts.add(lang.get(key).getAsString());
        }
        assertTrue(texts.size() == HelmStatus.values().length,
                "every HelmStatus must read as distinct player-visible text, got: " + texts);
    }

    @Test
    @DisplayName("every ActuatorExclusionReason resolves to a distinct string")
    void everyExclusionReasonHasAString() throws IOException {
        JsonObject lang = lang();
        Set<String> texts = new TreeSet<>();
        for (ActuatorExclusionReason reason : ActuatorExclusionReason.values()) {
            String key = "voidcraft.helm.exclusion." + reason.name().toLowerCase(java.util.Locale.ROOT);
            assertTrue(lang.has(key), "ActuatorExclusionReason." + reason + " has no string for " + key);
            texts.add(lang.get(key).getAsString());
        }
        assertTrue(texts.size() == ActuatorExclusionReason.values().length,
                "every exclusion reason must read as distinct player-visible text, got: " + texts);
    }

    @Test
    @DisplayName("every PropulsionFaultCode resolves to a distinct string")
    void everyAllocatorFaultCodeHasAString() throws IOException {
        JsonObject lang = lang();
        Set<String> texts = new TreeSet<>();
        for (PropulsionFaultCode fault : PropulsionFaultCode.values()) {
            String key = HelmConsolePresentation.allocatorFaultText(java.util.Optional.of(fault))
                    .orElseThrow().key();
            assertTrue(lang.has(key), "PropulsionFaultCode." + fault + " has no string for " + key);
            texts.add(lang.get(key).getAsString());
        }
        assertTrue(texts.size() == PropulsionFaultCode.values().length,
                "every allocator fault must read as distinct player-visible text, got: " + texts);
    }

    @Test
    @DisplayName("Issue #283: every autopilot mode, status and release reason resolves to a distinct string")
    void everyAutopilotValueHasAString() throws IOException {
        JsonObject lang = lang();
        distinct(lang, "AutopilotMode", java.util.Arrays.stream(AutopilotMode.values())
                .map(mode -> HelmConsolePresentation.modeText(mode).key()).toList());
        distinct(lang, "AutopilotStatus", java.util.Arrays.stream(AutopilotStatus.values())
                .map(status -> HelmConsolePresentation.statusText(status).key()).toList());
        distinct(lang, "AutopilotRelease", java.util.Arrays.stream(AutopilotRelease.values())
                .map(release -> HelmConsolePresentation.releaseText(release).key()).toList());
    }

    private static void distinct(JsonObject lang, String type, List<String> keys) {
        Set<String> texts = new TreeSet<>();
        for (String key : keys) {
            assertTrue(lang.has(key), type + " has no string for " + key);
            texts.add(lang.get(key).getAsString());
        }
        assertTrue(texts.size() == keys.size(), "every " + type + " must read as distinct text, got: " + texts);
    }

    @Test
    @DisplayName("every direction, and the remaining Helm presentation keys, resolve")
    void remainingKeysResolve() throws IOException {
        JsonObject lang = lang();
        List<String> keys = List.of(
                "voidcraft.helm.forward", "voidcraft.helm.back", "voidcraft.helm.up",
                "voidcraft.helm.down", "voidcraft.helm.port", "voidcraft.helm.starboard",
                "voidcraft.helm.direction.none",
                "voidcraft.helm.attitude", "voidcraft.helm.attitude_line", "voidcraft.helm.attitude.unavailable",
                "voidcraft.helm.speed", "voidcraft.helm.speed_line",
                "voidcraft.helm.thrust", "voidcraft.helm.thrust_line", "voidcraft.helm.thrust_achieved",
                "voidcraft.helm.excluded", "voidcraft.helm.exclusion.none", "voidcraft.helm.exclusion_row",
                "voidcraft.helm.assists", "voidcraft.helm.assists.none", "voidcraft.helm.assists.damping",
                "voidcraft.helm.assists.heading_hold", "voidcraft.helm.assists.velocity_match",
                "voidcraft.helm.token", "voidcraft.helm.token.held", "voidcraft.helm.token.free",
                "voidcraft.helm.control.held_by", "voidcraft.helm.status", "voidcraft.helm.fault",
                "voidcraft.helm.degraded",
                "voidcraft.unit.newtons", "voidcraft.unit.kilonewtons", "voidcraft.unit.meganewtons",
                "voidcraft.unit.giganewtons", "voidcraft.unit.metres", "voidcraft.unit.kilometres",
                "voidcraft.helm.signed.positive", "voidcraft.helm.signed.negative", "voidcraft.helm.signed.zero",
                "voidcraft.helm.altitude", "voidcraft.helm.altitude_line", "voidcraft.helm.throttle",
                "voidcraft.helm.autopilot", "voidcraft.helm.autopilot.line", "voidcraft.helm.autopilot.released",
                "voidcraft.helm.destination", "voidcraft.helm.destination_line", "voidcraft.helm.route",
                "voidcraft.helm.route_line", "voidcraft.helm.bearing", "voidcraft.helm.eta.seconds",
                "voidcraft.helm.eta.minutes", "voidcraft.helm.eta.hours", "voidcraft.helm.target",
                "voidcraft.helm.target.none", "voidcraft.helm.target_line", "voidcraft.helm.target_lost",
                "voidcraft.helm.keypad.heading", "voidcraft.helm.keypad.line", "voidcraft.helm.keypad.line.selected",
                "voidcraft.helm.keypad.value.positive", "voidcraft.helm.keypad.value.negative",
                "voidcraft.helm.keypad.minus_only", "voidcraft.helm.keypad.chat_hint",
                "voidcraft.helm.page.flight", "voidcraft.helm.page.nav",
                "voidcraft.bridge.ship_condition", "voidcraft.viewport.no_signal",
                "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning",
                "voidcraft.alert.critical");
        List<String> missing = new ArrayList<>();
        for (String key : keys) {
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "Helm keys with no string: " + missing);
    }
}
