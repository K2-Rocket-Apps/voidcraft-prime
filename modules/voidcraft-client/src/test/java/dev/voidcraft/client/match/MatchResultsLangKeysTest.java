package dev.voidcraft.client.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Issue #490: every string the results HUD asks for exists, or it renders as the raw key. */
class MatchResultsLangKeysTest {
    private static final String PREFIX = "voidcraft.match.results.";

    private static JsonObject lang() throws IOException {
        try (InputStream stream = MatchResultsLangKeysTest.class
                .getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    void everyHudLabelHasAString() throws IOException {
        List<String> keys = new ArrayList<>(List.of("hud_title", "hud_brand", "hud_caption", "hud_final", "hud_scroll",
                "no_winner", "debrief", "fleet_registry", "crew_performance", "side_a", "side_b", "kills_assists",
                "team_kills_tip", "team_damage", "team_damage_tip", "team_hulls", "label_shield_damage",
                "label_hull_damage", "label_shots_hits", "repairs", "share_hint", "empty"));
        for (String stat : List.of("kills", "assists", "repairs")) {
            keys.add("label_" + stat);
            keys.add("label_" + stat + "_short");
        }
        for (var column : MatchResultsLayout.Column.values()) {
            keys.add("column_" + column.name().toLowerCase(Locale.ROOT));
        }
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (String key : keys) {
            if (!lang.has(PREFIX + key)) { missing.add(PREFIX + key); }
        }
        assertEquals(Set.of(), missing);
    }

    @Test
    void shortLabelsAreSingleLetters() throws IOException {
        JsonObject lang = lang();
        for (String stat : List.of("kills", "assists", "repairs")) {
            assertEquals(1, lang.get(PREFIX + "label_" + stat + "_short").getAsString().length());
        }
    }
}
