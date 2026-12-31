package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The tractor's own shaders, as packed: what each definition says is what its programs use. No GL. */
class TractorShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";
    private static final List<String> SHADERS = List.of("tractor_beam", "tractor_mote", "tractor_metal", "tractor_lamp",
            "tractor_field", "tractor_glow", "tractor_shine");
    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Map<String, Integer> COUNT = Map.of("float", 1, "vec2", 2, "vec3", 3, "vec4", 4, "mat4", 16);

    private static String read(String name) throws IOException {
        try (InputStream stream = TractorShaderResourceTest.class.getResourceAsStream(ROOT + name)) {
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
    void everyShaderIsOurOwnAndWrittenForTheGamesGlsl() throws IOException {
        for (String shader : SHADERS) {
            JsonObject json = json(shader);
            for (String kind : List.of("vertex", "fragment")) {
                String program = program(json, kind);
                assertTrue(program.startsWith("tractor_"), shader + " uses " + program);
                assertTrue(read(program + (kind.equals("vertex") ? ".vsh" : ".fsh")).startsWith("#version 150"),
                        program);
            }
        }
    }

    /** Left out, vanilla's next shader sets its own blend again and paints the vignette black over the screen. */
    @Test
    void everyLightIsAddedToWhatIsThere() throws IOException {
        for (String shader : SHADERS) {
            JsonObject blend = json(shader).getAsJsonObject("blend");
            assertNotNull(blend, shader + " must declare its blend");
            assertEquals("add", blend.get("func").getAsString(), shader);
            assertEquals("1", blend.get("srcrgb").getAsString(), shader);
            // The metal itself is solid.
            assertEquals(shader.equals("tractor_metal") ? "0" : "1", blend.get("dstrgb").getAsString(), shader);
        }
    }

    /** A uniform the definition leaves out is never set, and nothing says so: the beam is just wrong. */
    @Test
    void theDefinitionsNameEveryUniformTheirProgramsUseAndNoOther() throws IOException {
        for (String shader : SHADERS) {
            JsonObject json = json(shader);
            Map<String, Integer> used = new TreeMap<>();
            for (String source : List.of(read(program(json, "vertex") + ".vsh"),
                    read(program(json, "fragment") + ".fsh"))) {
                Matcher found = UNIFORM.matcher(source);
                while (found.find()) {
                    used.put(found.group(2), COUNT.getOrDefault(found.group(1), 0));
                }
            }
            Map<String, Integer> told = new TreeMap<>();
            for (JsonElement sampler : json.getAsJsonArray("samplers")) {
                told.put(sampler.getAsJsonObject().get("name").getAsString(), 0);
            }
            for (JsonElement uniform : json.getAsJsonArray("uniforms")) {
                JsonObject one = uniform.getAsJsonObject();
                int count = one.get("count").getAsInt();
                told.put(one.get("name").getAsString(), count);
                assertEquals(count, one.getAsJsonArray("values").size(), shader + " " + one.get("name"));
            }
            assertEquals(told, used, shader);
        }
    }

    /**
     * By day the light layer burns bright light to white, so what shines holds itself back there. In space it must stay
     * the film's own: a power of nought is asked for, and nought to that power is nothing a graphics card knows.
     */
    @Test
    void whatShinesKeepsItsColourByDayAndTheFilmsOwnInSpace() throws IOException {
        for (String shader : List.of("tractor_beam", "tractor_mote", "tractor_field", "tractor_glow",
                "tractor_shine")) {
            String source = read(shader + ".fsh");
            assertTrue(Pattern.compile("/ \\(1\\.0 \\+ \\d\\.\\d \\* Day \\* most\\);").matcher(source).find(), shader);
            assertTrue(Pattern.compile(
                    "pow\\(max\\((\\w+) / max\\(most, 1e-4\\), 1e-4\\), vec3\\(\\d\\.\\d \\* Day\\)\\)")
                    .matcher(source).find(), shader + " must never raise nought to the power of nought");
        }
    }

    /**
     * The box is drawn by its far faces, so that the beam is there with the camera inside it. That needs its sides to
     * keep their hand: side, up and along must turn like x, y and z, or the near faces are drawn and it vanishes.
     */
    @Test
    void theBeamsBoxIsNotTurnedInsideOut() throws IOException {
        String vertex = read("tractor_beam.vsh");
        assertTrue(vertex.contains("vec3 side = normalize(cross(along, "), vertex);
        assertTrue(vertex.contains("vec3 up = cross(along, side);"), vertex);
    }
}
