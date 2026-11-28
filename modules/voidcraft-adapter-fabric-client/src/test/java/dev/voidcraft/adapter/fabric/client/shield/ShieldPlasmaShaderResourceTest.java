package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks the packed Fabric shader resources without requiring an OpenGL context. */
class ShieldPlasmaShaderResourceTest {
    private static final String ROOT = "/assets/voidcraft/shaders/core/shield_plasma";

    private static String read(String suffix) throws IOException {
        try (InputStream stream = ShieldPlasmaShaderResourceTest.class.getResourceAsStream(ROOT + suffix)) {
            assertNotNull(stream, ROOT + suffix + " must be packed into the client resources");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void resourceMatchesPositionTextureColourVertexFormat() throws IOException {
        JsonObject json = JsonParser.parseString(read(".json")).getAsJsonObject();
        List<String> attributes = new ArrayList<>();
        for (JsonElement entry : json.getAsJsonArray("attributes")) {
            attributes.add(entry.getAsString());
        }
        assertEquals(List.of("Position", "UV0", "Color"), attributes);
        String vertex = read(".vsh");
        assertTrue(vertex.startsWith("#version 150"));
        for (String attr : attributes) {
            assertTrue(vertex.contains(" " + attr + ";"), attr);
        }
        assertFalse(json.has("blend"), "renderer owns additive blend and GL state");
    }

    @Test
    void temporalPlasmaHasUniformsAndUsesAStableBoundedTextureBudget() throws IOException {
        JsonObject json = JsonParser.parseString(read(".json")).getAsJsonObject();
        List<String> uniforms = new ArrayList<>();
        for (JsonElement entry : json.getAsJsonArray("uniforms")) {
            uniforms.add(entry.getAsJsonObject().get("name").getAsString());
        }
        assertTrue(uniforms.containsAll(List.of("ModelViewMat", "ProjMat", "ColorModulator", "Time")));
        String fragment = read(".fsh");
        assertTrue(fragment.startsWith("#version 150"));
        assertTrue(fragment.contains("uniform float Time;"));
        assertTrue(fragment.contains("uniform sampler2D Sampler0;"));
        assertTrue(fragment.contains("vertexColor.a * energy"), "the CPU decides what shield area is visible");
        assertTrue(fragment.contains("float flowX = texture("));
        assertTrue(fragment.contains("float flowY = texture("));
        assertTrue(fragment.contains("float cloud = texture("));
        assertTrue(fragment.contains("float vein = texture("));
    }
}
