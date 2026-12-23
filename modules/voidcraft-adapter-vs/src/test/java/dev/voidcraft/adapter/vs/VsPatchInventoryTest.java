package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * ADR-0183: {@code docs/ship-engine-inventory/vs-patches.tsv} decides about every mixin the pinned Valkyrien Skies jar
 * applies, on the side the jar applies it. A new Valkyrien Skies version that adds one fails here, not in a playtest.
 */
class VsPatchInventoryTest {

    @Test
    void theListHoldsExactlyWhatThePinnedJarApplies() throws IOException {
        Map<String, String> applied = new TreeMap<>();
        for (String loader : List.of("common", "fabric")) {
            String config = "/valkyrienskies-" + loader + ".mixins.json";
            try (var in = VsPatchInventoryTest.class.getResourceAsStream(config)) {
                assertNotNull(in, config);
                var json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                add(applied, loader, "both", json.getAsJsonArray("mixins"));
                add(applied, loader, "client", json.getAsJsonArray("client"));
            }
        }
        Map<String, String> listed = new TreeMap<>();
        List<String> rows = Files.readAllLines(Path.of("docs/ship-engine-inventory/vs-patches.tsv"));
        for (String row : rows.subList(1, rows.size())) {
            String[] cells = row.split("\t", 3);
            listed.put(cells[0], cells[1]);
        }

        assertEquals(String.join("\n", lines(applied)), String.join("\n", lines(listed)));
    }

    private static void add(Map<String, String> applied, String loader, String side, JsonArray names) {
        // The jar names mod_compat.create.client.MixinValueBox in both lists. The common list applies on both sides, so
        // the client entry after it adds nothing.
        names.forEach(name -> applied.putIfAbsent(loader + ":" + name.getAsString(), side));
    }

    private static List<String> lines(Map<String, String> mixins) {
        return mixins.entrySet().stream().map(entry -> entry.getKey() + " " + entry.getValue()).toList();
    }
}
