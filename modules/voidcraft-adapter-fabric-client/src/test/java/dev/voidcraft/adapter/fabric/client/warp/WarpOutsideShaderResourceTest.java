package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.warp.BoreUniforms;
import dev.voidcraft.client.warp.OutsidePlain;
import dev.voidcraft.client.warp.OutsideUniforms;
import dev.voidcraft.client.warp.OutsideView;
import dev.voidcraft.client.warp.WarpOutsideConductor;
import dev.voidcraft.model.warp.Warp;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shaders a warp is drawn with from outside, as the game's loader reads them, without a graphics card: a uniform a
 * shader has and its JSON or the Java does not is silently zero in the game.
 */
class WarpOutsideShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";
    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform\\s+(?!sampler)(\\w+)\\s+(\\w+)\\s*;");

    private static String read(String file) throws IOException {
        try (InputStream in = WarpOutsideShaderResourceTest.class.getResourceAsStream(ROOT + file)) {
            assertNotNull(in, ROOT + file + " is packed with the client");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(String name) throws IOException {
        return JsonParser.parseString(read(name + ".json")).getAsJsonObject();
    }

    /** What the two halves of a program declare, by name. */
    private static Map<String, String> declared(String name) throws IOException {
        Map<String, String> found = new TreeMap<>();
        for (String half : new String[] {".vsh", ".fsh"}) {
            Matcher uniform = UNIFORM.matcher(read(name + half));
            while (uniform.find()) {
                String before = found.put(uniform.group(2), uniform.group(1));
                assertTrue(before == null || before.equals(uniform.group(1)), uniform.group(2) + " is one type");
            }
        }
        return found;
    }

    private static Map<String, String> listed(String name) throws IOException {
        Map<String, String> found = new TreeMap<>();
        for (JsonElement element : json(name).getAsJsonArray("uniforms")) {
            JsonObject entry = element.getAsJsonObject();
            int count = entry.get("count").getAsInt();
            String type = entry.get("type").getAsString();
            assertEquals(count, entry.getAsJsonArray("values").size());
            assertNull(found.put(entry.get("name").getAsString(), count == 1 ? type : "vec" + count));
        }
        return found;
    }

    private static Map<String, String> written(Consumer<BoreUniforms.Sink> write) {
        Map<String, String> found = new TreeMap<>();
        write.accept(new BoreUniforms.Sink() {
            private void put(String name, String type) {
                assertNull(found.put(name, type), name + " is set once");
            }

            @Override
            public void whole(String name, int value) {
                put(name, "int");
            }

            @Override
            public void number(String name, float value) {
                put(name, "float");
            }

            @Override
            public void numbers(String name, float[] values) {
                put(name, "vec" + values.length);
            }

            @Override
            public void matrix(String name, float[] columns) {
                put(name, "mat3");
            }
        });
        return found;
    }

    private static WarpOutsideConductor.Frame frame() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(new Warp.Event(Warp.EventKind.DEPART, 0, 0, 0, 40, 0, 1), 0);
        return outside.frame(0, 100_000_000, dev.voidcraft.client.bridge.AccessibilityConfig.defaults());
    }

    @Test
    @DisplayName("the shaders, their JSON and the Java agree on every uniform")
    void everyUniform() throws IOException {
        OutsideView view = new OutsideView();
        Map<String, String> cubes = declared("warp_cubes");
        assertTrue(cubes.size() >= 20, "the whole of the prototype's shader is here: " + cubes.keySet());
        assertEquals(cubes, listed("warp_cubes"));
        assertEquals(cubes, written(to -> OutsideUniforms.cubes(frame(), view, new float[3], to)));
        Map<String, String> cards = declared("warp_cards");
        assertTrue(cards.size() >= 10, cards.keySet().toString());
        assertEquals(cards, listed("warp_cards"));
        assertEquals(cards, written(to -> OutsideUniforms.card(frame().cards[0], view, OutsideUniforms.STEPS, to)));
        Map<String, String> shine = declared("warp_shine");
        assertTrue(shine.size() >= 8, shine.keySet().toString());
        assertEquals(shine, listed("warp_shine"));
        assertEquals(shine, written(to -> OutsideUniforms.shine(frame(), view, 640, 360, to)));
    }

    @Test
    @DisplayName("they are desktop GLSL 1.50 and read what the vertex buffer has")
    void theFiles() throws IOException {
        for (String name : new String[] {"warp_cubes", "warp_cards", "warp_shine"}) {
            JsonObject json = json(name);
            assertEquals(name.equals("warp_shine") ? 2 : 0,
                    json.has("samplers") ? json.getAsJsonArray("samplers").size() : 0);
            assertEquals("voidcraft:" + name, json.get("vertex").getAsString());
            assertEquals("voidcraft:" + name, json.get("fragment").getAsString());
            for (String half : new String[] {".vsh", ".fsh"}) {
                String source = read(name + half);
                assertTrue(source.startsWith("#version 150\n"), name + half);
                assertFalse(source.contains("precision ") || source.contains("layout(")
                        || source.contains("gl_InstanceID"), name + half);
                assertFalse(source.contains("while ("), "no loop without an end");
            }
            for (JsonElement attribute : json.getAsJsonArray("attributes")) {
                assertTrue(Pattern.compile("(?m)^in vec[23] " + attribute.getAsString() + ";")
                        .matcher(read(name + ".vsh")).find(), attribute.getAsString());
            }
            // What the vertex half hands over is what the fragment half takes.
            Matcher out = Pattern.compile("(?m)^((?:flat )?)out (\\w+ \\w+);").matcher(read(name + ".vsh"));
            int handed = 0;
            while (out.find()) {
                handed++;
                assertTrue(read(name + ".fsh").contains("\n" + out.group(1) + "in " + out.group(2) + ";"),
                        name + ": " + out.group(2));
            }
            assertTrue(handed >= (name.equals("warp_shine") ? 1 : 2));
        }
    }

    /**
     * The game remembers the blending the last shader asked for and does not set the same again. A shader that asks for
     * another leaves every additive render type of the game drawn wrongly after it, so these ask for the game's usual
     * one, and the renderer sets its own round each draw.
     */
    @Test
    @DisplayName("their blending is the game's usual one, and the renderer sets its own")
    void blending() throws IOException {
        for (String name : new String[] {"warp_cubes", "warp_cards", "warp_shine"}) {
            JsonObject blend = json(name).getAsJsonObject("blend");
            assertEquals("add", blend.get("func").getAsString());
            assertEquals("srcalpha", blend.get("srcrgb").getAsString());
            assertEquals("1-srcalpha", blend.get("dstrgb").getAsString());
        }
    }

    @Test
    @DisplayName("the blocks are lit once: they say so in their alpha, and the sunlight pass asks")
    void litOnce() throws IOException {
        assertTrue(read("warp_cubes.fsh").contains("vec3(1.0 / 2.2)), 0.0);"));
        assertTrue(read("space_sunlight.fsh").contains("weight *= smoothstep(0.0, 0.5, colour.a);"));
        // The plain faces too. Under a shader pack that pass is off, and a pack throws away what has no alpha.
        assertEquals(0, OutsidePlain.blockAlpha(false), "the sunlight pass leaves the plain faces alone");
        assertEquals(1, OutsidePlain.blockAlpha(true));
    }
}
