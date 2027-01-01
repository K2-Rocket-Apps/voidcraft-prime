package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** An emitter is drawn by its renderer: its block is only the plate under it, and its item a picture of it. */
class EmitterBlockModelTest {

    private static final String[] CLASSES = {"_light", "", "_capital", "_supercapital", "_strategic"};

    private static JsonObject json(String path) throws IOException {
        try (InputStream in = EmitterBlockModelTest.class.getResourceAsStream("/assets/voidcraft/" + path)) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void theBlockIsAPlateThatTheDrawnFootHides() throws IOException {
        var elements = json("models/block/tractor_emitter_plate.json").getAsJsonArray("elements");
        assertEquals(2, elements.size());
        var from = elements.get(0).getAsJsonObject().getAsJsonArray("from");
        var to = elements.get(0).getAsJsonObject().getAsJsonArray("to");
        // A model faces north, so what it is fixed by is its south side. The narrowest foot is one block wide.
        assertEquals(16, to.get(2).getAsInt());
        assertEquals(15, from.get(2).getAsInt());
        for (int side = 0; side < 2; side++) {
            assertTrue(from.get(side).getAsInt() >= 2 && to.get(side).getAsInt() <= 14, "it would show round the foot");
        }
        for (String grade : CLASSES) {
            assertEquals("voidcraft:block/tractor_emitter_plate",
                    json("models/block/tractor_emitter" + grade + ".json").get("parent").getAsString());
        }
    }

    /** The plate covers no whole face: with a room behind it, one would look out into space round it. */
    @Test
    void withARoomBehindItTheHullIsStillClosed() throws IOException {
        JsonObject back = json("models/block/tractor_emitter_plate.json").getAsJsonArray("elements").get(1)
                .getAsJsonObject();
        assertEquals("[0,0,16]", back.getAsJsonArray("from").toString());
        assertEquals("[16,16,16]", back.getAsJsonArray("to").toString());
        assertEquals(Set.of("north", "south"), back.getAsJsonObject("faces").keySet(), "seen from both sides");
        for (String face : List.of("north", "south")) {
            assertEquals("south", back.getAsJsonObject("faces").getAsJsonObject(face).get("cullface").getAsString(),
                    "it would show round the foot on a hull that is solid there");
        }
    }

    @Test
    void eachClassHasAPictureOfItsOwnInTheHand() throws IOException {
        for (String grade : CLASSES) {
            JsonObject model = json("models/item/tractor_emitter" + grade + ".json");
            assertEquals("minecraft:item/generated", model.get("parent").getAsString());
            assertEquals("voidcraft:item/tractor_emitter" + grade,
                    model.getAsJsonObject("textures").get("layer0").getAsString());
            assertNotNull(EmitterBlockModelTest.class.getResource("/assets/voidcraft/textures/item/tractor_emitter"
                    + grade + ".png"), grade);
        }
    }
}
