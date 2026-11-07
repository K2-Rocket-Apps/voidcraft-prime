package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan section 6.4, ADR-0152 Amendment 20: the Physical hologram's core shader matches the {@code NEW_ENTITY} vertices
 * {@link PhysicalPrimaryMesh} writes, declares the uniforms it sets, and leaves blending to the caller so the glow pass
 * can add. A GPU is not needed: the files are read as text, the way vanilla's loader reads them.
 */
class PhysicalShaderResourceTest {

    private static final String BASE = "/assets/voidcraft/shaders/core/transporter_hologram_physical";

    private static String read(String suffix) throws IOException {
        try (InputStream in = PhysicalShaderResourceTest.class.getResourceAsStream(BASE + suffix)) {
            assertNotNull(in, BASE + suffix + " is on the classpath");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("its attributes are NEW_ENTITY's, in order, and each is an input of the vertex shader")
    void attributes() throws IOException {
        JsonObject json = JsonParser.parseString(read(".json")).getAsJsonObject();
        List<String> attributes = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray("attributes")) {
            attributes.add(element.getAsString());
        }
        assertEquals(List.of("Position", "Color", "UV0", "UV1", "UV2", "Normal"), attributes);
        String vertex = read(".vsh");
        for (String attribute : attributes) {
            assertTrue(vertex.contains(" " + attribute + ";"), attribute + " is read by the vertex shader");
        }
        assertTrue(vertex.contains("in ivec2 UV1;") && vertex.contains("in ivec2 UV2;"),
                "the sprite bounds are shorts, read as integers");
    }

    @Test
    @DisplayName("Hull and Finish are declared in the JSON and the fragment shader; no fixed blend is named")
    void uniformsAndBlend() throws IOException {
        JsonObject json = JsonParser.parseString(read(".json")).getAsJsonObject();
        assertFalse(json.has("blend"), "the glow pass sets an additive blend of its own");
        JsonArray uniforms = json.getAsJsonArray("uniforms");
        List<String> names = new ArrayList<>();
        for (JsonElement element : uniforms) {
            names.add(element.getAsJsonObject().get("name").getAsString());
        }
        assertTrue(names.containsAll(List.of("ModelViewMat", "ProjMat", "ColorModulator", "Hull", "Finish")), names
                .toString());
        String fragment = read(".fsh");
        assertTrue(fragment.contains("uniform vec4 Hull;") && fragment.contains("uniform vec4 Finish;"));
        assertTrue(fragment.contains("textureGrad"), "the tiled texture keeps its mip level across block seams");
        assertTrue(fragment.contains("fract(local)"), "the texture is tiled inside its sprite");
    }
}
