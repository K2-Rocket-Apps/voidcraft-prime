package dev.voidcraft.adapter.fabric.client.transporter.look;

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
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The transporter beam's own shaders, as packed: what each definition says is what its programs use. No GL. */
class TransporterShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";
    private static final List<String> LIGHTS = List.of("transporter_column", "transporter_mote", "transporter_shine",
            "transporter_veil");
    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Map<String, Integer> COUNT = Map.of("float", 1, "int", 1, "vec2", 2, "vec3", 3, "vec4", 4,
            "mat3", 9, "mat4", 16);

    private static String read(String name) throws IOException {
        try (InputStream stream = TransporterShaderResourceTest.class.getResourceAsStream(ROOT + name)) {
            assertNotNull(stream, ROOT + name + " must be packed into the client resources");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(String shader) throws IOException {
        return JsonParser.parseString(read(shader + ".json")).getAsJsonObject();
    }

    /** Left out, vanilla's next shader sets its own blend again and paints the vignette black over the screen. */
    @Test
    void everyLightIsAddedToWhatIsThere() throws IOException {
        for (String shader : LIGHTS) {
            JsonObject blend = json(shader).getAsJsonObject("blend");
            assertNotNull(blend, shader + " must declare its blend");
            assertEquals("add", blend.get("func").getAsString(), shader);
            assertEquals("1", blend.get("srcrgb").getAsString(), shader);
            assertEquals("1", blend.get("dstrgb").getAsString(), shader);
        }
    }

    /** A uniform the definition leaves out is never set, and nothing says so: the beam is just wrong. */
    @Test
    void theDefinitionsNameEveryUniformTheirProgramsUseAndNoOther() throws IOException {
        for (String shader : List.of("transporter_column", "transporter_mote", "transporter_shine", "transporter_veil",
                "transporter_dissolve")) {
            JsonObject json = json(shader);
            Map<String, Integer> used = new TreeMap<>();
            for (String source : List.of(read(shader + ".vsh"), read(shader + ".fsh"))) {
                assertTrue(source.startsWith("#version 150"), shader);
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
                told.put(one.get("name").getAsString(), one.get("count").getAsInt());
                assertEquals(one.get("count").getAsInt(), one.getAsJsonArray("values").size(),
                        shader + " " + one.get("name"));
            }
            // The game gives its entity shaders these two whether they read them or not.
            used.keySet().removeAll(List.of("Light0_Direction", "Light1_Direction"));
            told.keySet().removeAll(List.of("Light0_Direction", "Light1_Direction"));
            assertEquals(told, used, shader);
        }
    }

    @Test
    void whatShinesKeepsItsColourByDayAndNeverRaisesNoughtToNought() throws IOException {
        for (String shader : List.of("transporter_column", "transporter_mote", "transporter_shine")) {
            String source = read(shader + ".fsh");
            assertTrue(Pattern.compile("/ \\(1\\.0 \\+ \\d\\.\\d \\* Day \\* most\\);").matcher(source).find(), shader);
            assertTrue(Pattern.compile(
                    "pow\\(max\\((\\w+) / max\\(most, 1e-4\\), 1e-4\\), vec3\\(\\d\\.\\d \\* Day\\)\\)")
                    .matcher(source).find(), shader);
        }
    }

    /** The box is drawn by its far faces: its sides must keep their hand, or it vanishes with the camera in it. */
    @Test
    void theColumnsBoxIsNotTurnedInsideOut() throws IOException {
        String vertex = read("transporter_column.vsh");
        assertTrue(vertex.contains("vec3 side = normalize(cross(Up, "), vertex);
        assertTrue(vertex.contains("vec3 other = cross(Up, side);"), vertex);
    }

    /** The body, its sheet of light and its motes go by one share of height against chance, or they part. */
    @Test
    void theBodyTheSheetAndTheMotesGoTogether() throws IOException {
        String sweep = String.format(Locale.ROOT, "%.1f", TransportFilm.SWEEP);
        String chance = String.format(Locale.ROOT, "%.1f", 1.0 - TransportFilm.SWEEP);
        assertTrue(read("transporter_dissolve.fsh").contains(chance + " * noise + " + sweep + " * shape"));
        assertTrue(read("transporter_column.fsh").contains("(Body.y - 0.15) / " + sweep));
        assertTrue(read("transporter_mote.vsh").contains("more * 0.3 + " + sweep + " * "));
    }

    /** #1114: the vertices come with the camera's turn in them, so the height on the body is taken with it undone. */
    @Test
    void theBodyIsMeasuredWithTheCamerasTurnUndone() throws IOException {
        assertTrue(read("transporter_dissolve.vsh").contains(
                "bodyPosition = (Back * vec4(Position, 1.0)).xyz - Body.xyz;"));
        assertTrue(read("transporter_dissolve.fsh").contains("dot(bodyPosition, Up)"));
    }
}
