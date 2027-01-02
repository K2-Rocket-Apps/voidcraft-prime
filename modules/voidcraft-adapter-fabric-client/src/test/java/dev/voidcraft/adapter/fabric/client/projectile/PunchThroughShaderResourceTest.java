package dev.voidcraft.adapter.fabric.client.projectile;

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
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** The shaders of a round through a shield, as packed: what each definition says is what its programs use. No GL. */
class PunchThroughShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";
    private static final List<String> SHADERS =
            List.of("torpedo_punch", "torpedo_soot", "torpedo_ember", "torpedo_chunk", "torpedo_plate");
    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Map<String, Integer> COUNT = Map.of("float", 1, "vec2", 2, "vec3", 3, "vec4", 4, "mat4", 16);

    private static String read(String name) throws IOException {
        try (InputStream stream = PunchThroughShaderResourceTest.class.getResourceAsStream(ROOT + name)) {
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
                assertTrue(program.startsWith("torpedo_"), shader + " uses " + program);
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
            // Soot and metal stand before what is behind them.
            boolean solid = shader.equals("torpedo_soot") || shader.equals("torpedo_plate");
            assertEquals(solid ? "1-srcalpha" : "1", blend.get("dstrgb").getAsString(), shader);
        }
    }

    /** A uniform the definition leaves out is never set, and nothing says so: the fire is just wrong. */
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

    /** Boxes are drawn by their far faces, so the cube has to be wound to be seen from outside. */
    @Test
    void theCubeIsNotTurnedInsideOut() {
        float[] cube = PunchThroughRenderer.cube();
        for (int i = 0; i < cube.length; i += 9) {
            Vector3f a = new Vector3f(cube[i], cube[i + 1], cube[i + 2]);
            Vector3f b = new Vector3f(cube[i + 3], cube[i + 4], cube[i + 5]);
            Vector3f c = new Vector3f(cube[i + 6], cube[i + 7], cube[i + 8]);
            Vector3f out = new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a));
            assertTrue(out.dot(new Vector3f(a).add(b).add(c)) > 0.0f, "triangle " + i / 9);
        }
    }
}
