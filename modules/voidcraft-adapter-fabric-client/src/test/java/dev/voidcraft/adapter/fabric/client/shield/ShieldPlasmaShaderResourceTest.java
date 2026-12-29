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
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Checks the packed Plasma shaders against their JSON and the code that feeds them, without an OpenGL context. */
class ShieldPlasmaShaderResourceTest {

    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");

    private static String read(String name) throws IOException {
        String path = "/assets/voidcraft/shaders/core/" + name;
        try (InputStream stream = ShieldPlasmaShaderResourceTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path + " must be packed into the client resources");
            // A Windows checkout's shaders end their lines in CRLF; the patterns below match on LF.
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static JsonObject json(String shader) throws IOException {
        return JsonParser.parseString(read(shader + ".json")).getAsJsonObject();
    }

    @ParameterizedTest
    @CsvSource({"PLASMA,1,1", "LENS,1,0", "LIGHT,1,1", "FLARE,1,1", "SPARK,1,1", "SHARD,1,1", "BLUR,1,0",
        "GLOW,1,1-srcalpha"})
    @DisplayName("each shader declares the blend it is drawn with: with none, or another, the game may put that back")
    void declaresItsBlend(ShieldPlasmaShaders.Part part, String source, String behind) throws IOException {
        JsonObject blend = json(part.file).getAsJsonObject("blend");
        assertNotNull(blend, "a core shader with no blend switches blending off for its draw");
        assertEquals("add", blend.get("func").getAsString());
        assertEquals(source, blend.get("srcrgb").getAsString());
        assertEquals(behind, blend.get("dstrgb").getAsString());
    }

    @ParameterizedTest
    @EnumSource(ShieldPlasmaShaders.Part.class)
    @DisplayName("every uniform the GLSL reads is in the JSON with its size, or it would silently stay zero")
    void jsonListsEveryUniform(ShieldPlasmaShaders.Part part) throws IOException {
        Map<String, Integer> read = new TreeMap<>();
        for (String stage : new String[] {"vertex", "fragment"}) {
            String source = read(json(part.file).get(stage).getAsString().replace("voidcraft:", "")
                    + (stage.equals("vertex") ? ".vsh" : ".fsh"));
            assertTrue(source.startsWith("#version 150"));
            Matcher each = UNIFORM.matcher(source);
            while (each.find()) {
                read.put(each.group(2), switch (each.group(1)) {
                    case "sampler2D" -> 0;
                    case "float" -> 1;
                    case "vec2" -> 2;
                    case "vec3" -> 3;
                    case "mat4" -> 16;
                    default -> throw new AssertionError("unexpected type " + each.group());
                });
            }
        }
        Map<String, Integer> listed = new TreeMap<>();
        for (JsonElement each : json(part.file).getAsJsonArray("uniforms")) {
            JsonObject uniform = each.getAsJsonObject();
            int count = uniform.get("count").getAsInt();
            assertEquals(count, uniform.getAsJsonArray("values").size(), uniform.toString());
            listed.put(uniform.get("name").getAsString(), count);
        }
        for (JsonElement each : json(part.file).getAsJsonArray("samplers")) {
            listed.put(each.getAsJsonObject().get("name").getAsString(), 0);
        }
        assertEquals(read, listed);
    }

    @Test
    @DisplayName("every shader that takes all of a ship's events lights as many as the code sends")
    void lightsEveryEventSent() throws IOException {
        for (String file : new String[] {"shield_plasma.vsh", "shield_plasma.fsh", "shield_light.fsh"}) {
            String source = read(file);
            for (int i = 0; i < PlasmaEvents.MOST; i++) {
                assertTrue(source.contains("uniform mat4 Hit" + i + ";"), file + " Hit" + i);
                assertTrue(Pattern.compile("if \\(Count > " + i + "\\.5\\) [^\n]*\\(Hit" + i + "[,)]").matcher(source)
                        .find(), file + " uses Hit" + i);
            }
            assertFalse(source.contains("Hit" + PlasmaEvents.MOST), "no more than it is sent");
        }
    }

    @Test
    @DisplayName("the shaders wait for a Nullstar's burst as long as the code does")
    void oneBurst() throws IOException {
        String wait = ", " + PlasmaEvents.DRAWN_SECONDS + ");";
        for (String file : new String[] {"shield_plasma.vsh", "shield_flare.vsh", "shield_spark.vsh"}) {
            assertTrue(Pattern.compile("if \\(by < 6\\.5\\) return vec4\\([^\n]*" + Pattern.quote(wait))
                    .matcher(read(file)).find(), file);
        }
        assertTrue(read("shield_light.fsh").contains("h[1].x - " + PlasmaEvents.DRAWN_SECONDS + ")"));
    }

    @Test
    @DisplayName("the dent the skin is lit by is the dent it is bent by")
    void oneDent() throws IOException {
        Pattern lift = Pattern.compile("(?s)float source\\(.*?float lift\\(.*?\n}\n");
        Matcher bent = lift.matcher(read("shield_plasma.vsh"));
        Matcher lit = lift.matcher(read("shield_plasma.fsh"));
        assertTrue(bent.find() && lit.find());
        assertEquals(bent.group(), lit.group());
    }
}
