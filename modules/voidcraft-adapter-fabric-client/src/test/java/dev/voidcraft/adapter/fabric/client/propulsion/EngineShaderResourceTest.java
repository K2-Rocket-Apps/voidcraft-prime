package dev.voidcraft.adapter.fabric.client.propulsion;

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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Checks the packed engine shaders against their JSON and the code that feeds them, without an OpenGL context: what
 * the game would otherwise only find out at load (a missing file, a stage pair that does not link) or never (a uniform
 * the JSON does not list stays zero, silently).
 */
class EngineShaderResourceTest {

    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Pattern IN = Pattern.compile("(?m)^in (\\w+) (\\w+);");
    private static final Pattern OUT = Pattern.compile("(?m)^out (\\w+) (\\w+);");

    private static String read(String name) throws IOException {
        String path = "/assets/voidcraft/shaders/core/" + name;
        try (InputStream stream = EngineShaderResourceTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path + " must be packed into the client resources");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(EngineShaders.Part part) throws IOException {
        return JsonParser.parseString(read(part.file + ".json")).getAsJsonObject();
    }

    /** One stage's GLSL, as the JSON names it. */
    private static String stage(EngineShaders.Part part, String stage) throws IOException {
        String source = read(json(part).get(stage).getAsString().replace("voidcraft:", "")
                + (stage.equals("vertex") ? ".vsh" : ".fsh"));
        assertTrue(source.startsWith("#version 150"), part + " " + stage + " is GLSL 150, as the game's own are");
        return source;
    }

    private static Map<String, String> declared(Pattern pattern, String source) {
        Map<String, String> found = new LinkedHashMap<>();
        Matcher each = pattern.matcher(source);
        while (each.find()) {
            found.put(each.group(2), each.group(1));
        }
        return found;
    }

    private static int size(String type) {
        return switch (type) {
            case "sampler2D" -> 0;
            case "float" -> 1;
            case "vec2" -> 2;
            case "vec3" -> 3;
            case "vec4" -> 4;
            case "mat4" -> 16;
            default -> throw new AssertionError("unexpected uniform type " + type);
        };
    }

    /**
     * The blend each pass is drawn with, as {@code EngineFireRenderer} sets it ({@code LightLayer.blend}: source one,
     * behind as given) and, for the two shield passes, as the shield's own test has it.
     */
    @ParameterizedTest
    @CsvSource({"FIRE,1,1", "HEAT,1,0", "LIGHT,1,1", "TRAIL,1,1", "BLUR,1,0", "GLOW,1,1-srcalpha"})
    @DisplayName("each shader declares the blend it is drawn with: with none, or another, the game may put that back")
    void declaresItsBlend(EngineShaders.Part part, String source, String behind) throws IOException {
        JsonObject blend = json(part).getAsJsonObject("blend");
        assertNotNull(blend, "a core shader with no blend switches blending off for its draw");
        assertEquals("add", blend.get("func").getAsString());
        assertEquals(source, blend.get("srcrgb").getAsString());
        assertEquals(behind, blend.get("dstrgb").getAsString());
    }

    @Test
    @DisplayName("with flashes reduced nothing beats or flashes")
    void calmIsCalm() throws IOException {
        String fire = stage(EngineShaders.Part.FIRE, "fragment");
        assertTrue(fire.contains("float soft = Calm > 0.5 ? 0.0 : 1.0;"));
        assertTrue(fire.contains("mix(0.45, 0.06 + 1.45 * puff, soft)"), "puffs");
        assertTrue(fire.contains("* Kick.y * soft"), "the flash as a blast snaps on");
    }

    @Test
    @DisplayName("the flame beats in the time its light does, and raises dust as far as the code looks for ground")
    void theFlameKeepsItsTime() throws IOException {
        String fire = stage(EngineShaders.Part.FIRE, "fragment");
        // The shader takes the sorts one after the other, in the order of the code.
        List<Double> beats = new ArrayList<>();
        Matcher each = Pattern.compile("beat\\(z, [^,]+, ([0-9.]+)\\)").matcher(fire);
        while (each.find()) {
            beats.add(Double.valueOf(each.group(1)));
        }
        assertEquals(Arrays.stream(EngineLook.Act.values()).map(act -> act.beats).toList(), beats);
        assertEquals(4, EngineFireRenderer.DUST, "the shader takes what is over 3.5 for dust");
        assertTrue(fire.contains("Act > 3.5 ? vec4(dust(p), 0.0)"));
        assertTrue(fire.contains("const float DUST_REACH = " + EngineLook.DUST_REACH + ";"));
    }

    @Test
    @DisplayName("each sort's streak glows as long as the code keeps it, and its corners are laid as the shader reads")
    void aStreakKeepsItsTime() throws IOException {
        String trail = stage(EngineShaders.Part.TRAIL, "fragment");
        for (EngineLook.Act act : EngineLook.Act.values()) {
            assertTrue(trail.contains(String.format(java.util.Locale.ROOT, "const float %s = %.2f;", act,
                    act.streak / 20.0)), act + " glows " + act.streak + " ticks");
        }
        assertEquals(List.of("Position", "UV0", "Color", "Run"), EngineShaders.STREAK.getElementAttributeNames());
        assertEquals(3 * 4 + 2 * 4 + 4 + 2 * 4, EngineShaders.STREAK.getVertexSize());
    }

    @Test
    @DisplayName("a streak's pattern lies as it did when the camera's place starts over: it fits in a whole number")
    void aStreakNeverJumps() throws IOException {
        String trail = stage(EngineShaders.Part.TRAIL, "fragment");
        List<Double> scales = new ArrayList<>();
        Matcher each = Pattern.compile(
                "(?:noise\\([pq] \\* |grains\\(.*?, (?=[0-9.]+, [0-9.]+\\)))([0-9.]+)").matcher(trail);
        while (each.find()) {
            scales.add(Double.valueOf(each.group(1)));
        }
        assertEquals(11, scales.size(), "every sample of the noise and the grains: " + scales);
        for (double scale : scales) {
            // The noise, and with it the grains' draw of lots, comes round after 256 of its cells.
            assertEquals(0.0, scale * EngineFireRenderer.STREAK_REPEAT % 256.0, 1e-9, "scale " + scale);
        }
        assertTrue(trail.contains("vec3 cell = mod(floor(p * fine), 256.0);"), "the grains' lots come round too");
    }

    @ParameterizedTest
    @EnumSource(EngineShaders.Part.class)
    @DisplayName("every uniform the GLSL reads is in the JSON with its size, and both stages give it one type")
    void jsonListsEveryUniform(EngineShaders.Part part) throws IOException {
        Map<String, Integer> read = new TreeMap<>();
        Map<String, String> types = new TreeMap<>();
        for (String stage : new String[] {"vertex", "fragment"}) {
            for (Map.Entry<String, String> uniform : declared(UNIFORM, stage(part, stage)).entrySet()) {
                String before = types.putIfAbsent(uniform.getKey(), uniform.getValue());
                assertTrue(before == null || before.equals(uniform.getValue()),
                        part + ": " + uniform.getKey() + " is a " + before + " in one stage, a " + uniform.getValue()
                                + " in the other, and the program does not link");
                read.put(uniform.getKey(), size(uniform.getValue()));
            }
        }
        Map<String, Integer> listed = new TreeMap<>();
        for (JsonElement each : json(part).getAsJsonArray("uniforms")) {
            JsonObject uniform = each.getAsJsonObject();
            int count = uniform.get("count").getAsInt();
            assertEquals(count, uniform.getAsJsonArray("values").size(), uniform.toString());
            listed.put(uniform.get("name").getAsString(), count);
        }
        for (JsonElement each : json(part).getAsJsonArray("samplers")) {
            listed.put(each.getAsJsonObject().get("name").getAsString(), 0);
        }
        assertEquals(read, listed, part.file);
    }

    @ParameterizedTest
    @EnumSource(EngineShaders.Part.class)
    @DisplayName("what the vertex stage hands on is what the fragment stage takes in")
    void stagesLink(EngineShaders.Part part) throws IOException {
        Map<String, String> handed = declared(OUT, stage(part, "vertex"));
        for (Map.Entry<String, String> taken : declared(IN, stage(part, "fragment")).entrySet()) {
            assertEquals(taken.getValue(), handed.get(taken.getKey()),
                    part + ": the fragment stage's " + taken.getKey());
        }
    }

    /** The attributes of the vertex format {@link EngineShaders#register} gives each part. */
    @ParameterizedTest
    @CsvSource({"FIRE,Position", "HEAT,Position", "LIGHT,Position", "TRAIL,Position UV0 Color Run"})
    @DisplayName("each shader takes the vertex format the code registers it with, in its order")
    void takesItsVertexFormat(EngineShaders.Part part, String attributes) throws IOException {
        List<String> listed = new ArrayList<>();
        json(part).getAsJsonArray("attributes").forEach(each -> listed.add(each.getAsString()));
        assertEquals(List.of(attributes.split(" ")), listed, part.file + ".json");
        assertEquals(List.of(attributes.split(" ")), new ArrayList<>(declared(IN, stage(part, "vertex")).keySet()),
                part.file + " vertex stage");
    }

    @Test
    @DisplayName("the light takes as many lamps as the code sends, two to a matrix, and no more")
    void lightsEveryLampSent() throws IOException {
        String source = stage(EngineShaders.Part.LIGHT, "fragment");
        int matrices = EngineFireRenderer.MOST_LAMPS / 2;
        assertEquals(EngineFireRenderer.MOST_LAMPS, 2 * matrices, "lamps go two to a matrix");
        assertTrue(Pattern.compile("[^\n]*\\(Lamp0[,)]").matcher(source).find(), "Lamp0 is used");
        for (int i = 0; i < matrices; i++) {
            assertTrue(source.contains("uniform mat4 Lamp" + i + ";"), "Lamp" + i);
            if (i > 0) {
                assertTrue(Pattern.compile("if \\(Count > " + 2 * i + "\\.5\\) [^\n]*\\(Lamp" + i + "[,)]")
                        .matcher(source).find(), "Lamp" + i + " is used once lamp " + (2 * i + 1) + " is sent");
            }
        }
        assertFalse(source.contains("Lamp" + matrices), "no more than it is sent");
    }
}
