package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The warp's own shaders, as packed: each definition names programs that exist and declares what they use. No GL. */
class WarpShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";
    private static final List<String> SHADERS = List.of("warp_wall", "warp_sky", "warp_net", "warp_line", "warp_dot",
            "warp_post", "warp_hull", "warp_lens", "warp_tunnel", "warp_hole", "warp_blocks", "warp_cut");

    private static String read(String name) throws IOException {
        try (InputStream stream = WarpShaderResourceTest.class.getResourceAsStream(ROOT + name)) {
            assertNotNull(stream, ROOT + name + " must be packed into the client resources");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(String shader) throws IOException {
        return JsonParser.parseString(read(shader + ".json")).getAsJsonObject();
    }

    private static String program(JsonObject json, String kind) {
        return json.get(kind).getAsString().replace("voidcraft:", "");
    }

    @Test
    void everyDefinitionNamesItsOwnWarpProgramsAndDeclaresABlend() throws IOException {
        for (String shader : SHADERS) {
            JsonObject json = json(shader);
            String vertex = program(json, "vertex");
            String fragment = program(json, "fragment");
            assertTrue(vertex.startsWith("warp_") && fragment.startsWith("warp_"), shader + " uses warp programs only");
            assertTrue(read(vertex + ".vsh").startsWith("#version 150"), vertex);
            assertTrue(read(fragment + ".fsh").startsWith("#version 150"), fragment);
            // A definition with no blend turns blending off for the draw: black strings and a brown viewscreen. The
            // renderer applies this same mode first, so binding the shader then leaves the renderer's own blend alone.
            assertTrue(json.has("blend"), shader + " must declare a blend");
            JsonObject blend = json.getAsJsonObject("blend");
            assertEquals("add", blend.get("func").getAsString(), shader);
            assertEquals("srcalpha", blend.get("srcrgb").getAsString(), shader);
            assertEquals("1-srcalpha", blend.get("dstrgb").getAsString(), shader);
        }
    }

    @Test
    void attributesMatchTheVertexFormatsTheyAreRegisteredWith() throws IOException {
        assertEquals(List.of("Position"), attributes("warp_wall"));
        assertEquals(List.of("Position"), attributes("warp_sky"));
        assertEquals(List.of("Position", "UV0"), attributes("warp_net"));
        assertEquals(List.of("Position", "Color", "UV0"), attributes("warp_line"));
        assertEquals(List.of("Position", "Color", "UV0"), attributes("warp_dot"));
        assertEquals(List.of("Position"), attributes("warp_post"));
        assertEquals(List.of("Position"), attributes("warp_hull"));
        assertEquals(List.of("Position"), attributes("warp_lens"));
        assertEquals(List.of("Position"), attributes("warp_tunnel"));
        assertEquals(List.of("Position"), attributes("warp_hole"));
        assertEquals(List.of("Position", "UV0", "Color", "Normal"), attributes("warp_blocks"));
        assertEquals(List.of("Position"), attributes("warp_cut"));
        for (String shader : SHADERS) {
            String vertex = read(program(json(shader), "vertex") + ".vsh");
            for (String attribute : attributes(shader)) {
                assertTrue(vertex.contains("in vec") && vertex.contains(" " + attribute + ";"), shader + " "
                        + attribute);
            }
        }
    }

    /** The pull is a smear at any size of the picture: four copies stood apart as four ships on a wide screen. */
    @Test
    void thePullTakesAsManyCopiesAsItIsLong() throws IOException {
        String lens = read("warp_lens.fsh");
        assertTrue(lens.contains("length(o * size)"), "its copies go by how many pixels it is long");
        assertFalse(lens.contains("uv + o * 0.33"), "four copies at fixed places");
    }

    @Test
    void everyUniformTheProgramsDeclareIsDefined() throws IOException {
        Pattern declared = Pattern.compile("uniform\\s+(?:float|vec[234]|mat4)\\s+(\\w+);");
        for (String shader : SHADERS) {
            JsonObject json = json(shader);
            List<String> names = new ArrayList<>();
            for (JsonElement u : json.getAsJsonArray("uniforms")) {
                names.add(u.getAsJsonObject().get("name").getAsString());
            }
            String source = read(program(json, "vertex") + ".vsh") + read(program(json, "fragment") + ".fsh");
            Matcher m = declared.matcher(source);
            while (m.find()) {
                assertTrue(names.contains(m.group(1)), shader + " defines uniform " + m.group(1));
            }
        }
    }

    @Test
    void theWallIsTheMoviesFresnelRimFlowAndBowSweep() throws IOException {
        String wall = read("warp_wall.fsh");
        assertTrue(wall.contains("pow(f, 5.0)"), "the Fresnel rim");
        assertTrue(wall.contains("d.z - (1.1 - 2.2 * Reveal)"), "the reveal sweeps from the bow");
        assertTrue(wall.contains("Inside"), "the inside glow for her crew");
        assertTrue(wall.contains("1.0 - exp(-c * 1.15)"), "added as light");
    }

    @Test
    void theSkyIsTheMoviesFourStreakLayers() throws IOException {
        String sky = read("warp_sky.fsh");
        assertTrue(sky.contains("for (int i = 0; i < 4; i++)"));
        assertTrue(sky.contains("34.0 + fi * 41.0"));
        assertTrue(sky.contains("pow(fw, 90.0)"), "the glow far ahead");
    }

    @Test
    void theStringsHaveTheMoviesThreeModes() throws IOException {
        String net = read("warp_net.vsh");
        assertTrue(net.contains("Md < 0.5"), "the bow");
        assertTrue(net.contains("Md < 1.5"), "the net");
        assertTrue(net.contains("Q * 58.0"), "the wake");
    }

    private static List<String> attributes(String shader) throws IOException {
        List<String> out = new ArrayList<>();
        for (JsonElement entry : json(shader).getAsJsonArray("attributes")) {
            out.add(entry.getAsString());
        }
        return out;
    }
}
