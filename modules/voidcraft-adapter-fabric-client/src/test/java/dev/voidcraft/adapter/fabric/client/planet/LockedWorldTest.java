package dev.voidcraft.adapter.fabric.client.planet;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** A player whose world is locked reads why, and what they can do, in words. */
class LockedWorldTest {

    @Test
    void everyReasonIsToldInWords() throws IOException {
        JsonObject words;
        try (var file = LockedWorldTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            words = JsonParser.parseReader(new InputStreamReader(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        assertNotNull(words.get(LockedWorld.TITLE), LockedWorld.TITLE);
        for (PlanetWorldAccess.Why why : PlanetWorldAccess.Why.values()) {
            String key = LockedWorld.words(why);
            assertNotNull(words.get(key), key);
            assertTrue(words.get(key).getAsString().contains("backup"), "what they can do: " + key);
        }
    }
}
