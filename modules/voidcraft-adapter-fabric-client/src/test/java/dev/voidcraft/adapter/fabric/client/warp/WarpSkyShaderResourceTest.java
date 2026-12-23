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
import dev.voidcraft.client.warp.BoreView;
import dev.voidcraft.client.warp.WarpConductor;
import dev.voidcraft.client.warp.WarpSkyLook;
import dev.voidcraft.client.warp.WindowLight;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The warp's core shaders as the game's loader reads them, without a graphics card: a uniform the shader has and the
 * JSON or the Java does not is silently zero in the game.
 */
class WarpSkyShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";
    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform\\s+(\\w+)\\s+(\\w+)\\s*;");

    private static String read(String file) throws IOException {
        try (InputStream in = WarpSkyShaderResourceTest.class.getResourceAsStream(ROOT + file)) {
            assertNotNull(in, ROOT + file + " is packed with the client");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(String name) throws IOException {
        return JsonParser.parseString(read(name + ".json")).getAsJsonObject();
    }

    /** What a fragment shader declares, by name, textures left out. */
    private static Map<String, String> declared(String source) {
        Map<String, String> found = new TreeMap<>();
        Matcher uniform = UNIFORM.matcher(source);
        while (uniform.find()) {
            if (!uniform.group(1).startsWith("sampler")) {
                assertNull(found.put(uniform.group(2), uniform.group(1)), uniform.group(2) + " is declared once");
            }
        }
        return found;
    }

    /** What the JSON lists, by name, in GLSL's own words, with as many start values as it says. */
    private static Map<String, String> listed(JsonObject json) {
        Map<String, String> found = new TreeMap<>();
        for (JsonElement element : json.getAsJsonArray("uniforms")) {
            JsonObject entry = element.getAsJsonObject();
            String name = entry.get("name").getAsString();
            int count = entry.get("count").getAsInt();
            String type = switch (entry.get("type").getAsString()) {
                case "int" -> "int";
                case "float" -> count == 1 ? "float" : "vec" + count;
                case "matrix3x3" -> "mat3";
                case "matrix4x4" -> "mat4";
                default -> "unknown";
            };
            int values = type.equals("mat3") ? 9 : type.equals("mat4") ? 16 : count;
            assertEquals(values, entry.getAsJsonArray("values").size(), name + " has every start value");
            assertNull(found.put(name, type), name + " is listed once");
        }
        return found;
    }

    /** What the Java sets, by name. */
    private static Map<String, String> written() {
        Map<String, String> found = new TreeMap<>();
        BoreUniforms.write(new WarpConductor.Frame(), new BoreView(), WarpSkyLook.of(true, true, false, false, true),
                new BoreUniforms.Sink() {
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
                        assertEquals(9, columns.length, name);
                        put(name, "mat3");
                    }
                });
        return found;
    }

    @Test
    @DisplayName("the sky's shader, its JSON and the Java agree on every uniform")
    void everyUniform() throws IOException {
        Map<String, String> shader = declared(read("warp_sky.fsh"));
        assertTrue(shader.size() > 40, "the whole of the prototype's shader is here: " + shader.keySet());
        assertEquals(shader, listed(json("warp_sky")), "the JSON lists what the shader declares");
        assertEquals(shader, written(), "the Java sets what the shader declares");
    }

    @Test
    @DisplayName("the sky's shader is desktop GLSL 1.50, reads no texture and lays its light over the stars")
    void theSky() throws IOException {
        String source = read("warp_sky.fsh");
        assertTrue(source.startsWith("#version 150\n"), "Minecraft's own version");
        assertFalse(source.contains("precision "), "no mobile precision lines");
        assertFalse(source.contains("layout("), "attributes are listed in the JSON");
        assertFalse(source.contains("sampler"), "everything it draws is worked out, not read");
        JsonObject blend = json("warp_sky").getAsJsonObject("blend");
        assertEquals("add", blend.get("func").getAsString());
        assertEquals("1", blend.get("srcrgb").getAsString(), "its colour already has its cover in it");
        assertEquals("1-srcalpha", blend.get("dstrgb").getAsString());
    }

    @Test
    @DisplayName("past the end of the bore its colour goes with its cover: what is left would glow over the stars")
    void pastTheEnd() throws IOException {
        // The blend adds the colour whatever the cover is, so a pixel with no cover has to have no colour.
        Matcher end = Pattern.compile("if \\(rd\\.z < 0\\.0 && uEnd < 0\\) \\{(.*?)\\n        \\}", Pattern.DOTALL)
                .matcher(read("warp_sky.fsh"));
        assertTrue(end.find(), "the way out has a case for what lies abeam and astern");
        assertTrue(end.group(1).contains("cover = uDeep * here;") && end.group(1).contains("col *= here;"),
                "cover and colour both go:" + end.group(1));
    }

    @Test
    @DisplayName("the wall march has a fixed ceiling, whatever number it is sent")
    void bounded() throws IOException {
        Matcher loop = Pattern.compile("for \\(int \\w+ = 0; \\w+ < (\\d+); \\w+\\+\\+\\)").matcher(
                read("warp_sky.fsh"));
        int loops = 0;
        while (loop.find()) {
            loops++;
            assertTrue(Integer.parseInt(loop.group(1)) <= 64, loop.group());
        }
        assertEquals(3, loops, "the wall march, the tracers and the loose cubes");
        assertFalse(read("warp_sky.fsh").contains("while"), "no loop without an end");
    }

    @Test
    @DisplayName("every warp shader draws a screen-filling square and names what it reads")
    void screens() throws IOException {
        for (String name : new String[] {"warp_sky", "warp_smooth", "warp_room"}) {
            JsonObject json = json(name);
            assertEquals("voidcraft:" + name, json.get("fragment").getAsString());
            assertEquals("voidcraft:warp_screen", json.get("vertex").getAsString());
            assertEquals("[\"Position\"]", json.getAsJsonArray("attributes").toString());
        }
        String vertex = read("warp_screen.vsh");
        assertTrue(vertex.startsWith("#version 150\n"));
        assertTrue(vertex.contains("in vec3 Position;") && vertex.contains("gl_Position = vec4(Position.xy, "));
        assertTrue(vertex.contains("out vec2 screen;") && read("warp_sky.fsh").contains("in vec2 screen;"));
    }

    @Test
    @DisplayName("the smoothing pass reads one picture a fixed number of times and lays it over the stars")
    void smoothing() throws IOException {
        String source = read("warp_smooth.fsh");
        assertTrue(source.startsWith("#version 150\n"));
        assertEquals(declared(source), listed(json("warp_smooth")), "the JSON lists what the shader declares");
        assertTrue(source.contains("uniform sampler2D Sampler0;"));
        assertEquals("[{\"name\":\"Sampler0\"}]", json("warp_smooth").getAsJsonArray("samplers").toString());
        assertFalse(source.contains("for (") || source.contains("while"), "no search along the edge");
        int reads = source.split("texture\\(Sampler0", -1).length - 1;
        assertTrue(reads >= 5 && reads <= 9, "a handful of reads a pixel: " + reads);
        assertEquals("1-srcalpha", json("warp_smooth").getAsJsonObject("blend").get("dstrgb").getAsString());
    }

    @Test
    @DisplayName("the room light reads the picture, its depth and the volume, and is laid out as WindowLight packs it")
    void rooms() throws IOException {
        String source = read("warp_room.fsh");
        assertTrue(source.startsWith("#version 150\n"));
        assertEquals(declared(source), listed(json("warp_room")), "the JSON lists what the shader declares");
        assertEquals("[{\"name\":\"Sampler0\"},{\"name\":\"Sampler1\"},{\"name\":\"Sampler2\"}]",
                json("warp_room").getAsJsonArray("samplers").toString());
        assertTrue(source.contains("const vec3 BOX = vec3(" + WindowLight.WIDE + ".0, " + WindowLight.HIGH + ".0, "
                + WindowLight.LONG + ".0);"), "the same box");
        assertTrue(source.contains("const float ACROSS = " + WindowLight.FLOORS_ACROSS + ".0;"));
        assertFalse(source.contains("for (") || source.contains("while"), "a fixed number of reads");
        JsonObject blend = json("warp_room").getAsJsonObject("blend");
        assertEquals("1", blend.get("srcrgb").getAsString());
        assertEquals("0", blend.get("dstrgb").getAsString(), "it writes the picture back, lit");
    }

    /**
     * A light makes a wall's own colours brighter; one that is added whatever is there is fog. The gain that undoes the
     * dark of the light map is some thirty times, so the smallest share of it that is not the wall's greys every seam.
     */
    @Test
    @DisplayName("what the room light adds is the wall's own colour, so a black seam between lit plates stays black")
    void noFog() throws IOException {
        Matcher laid = Pattern.compile("vec3 added = ([^;]+);").matcher(read("warp_room.fsh"));
        assertTrue(laid.find(), "the light is worked out in one place");
        int depth = 0;
        StringBuilder terms = new StringBuilder();
        for (char c : laid.group(1).toCharArray()) {
            depth += c == '(' ? 1 : c == ')' ? -1 : 0;
            terms.append(depth == 0 && (c == '+' || c == '-') ? '\n' : c);
        }
        for (String term : terms.toString().split("\n")) {
            assertTrue(Pattern.compile("(^|\\* *)own\\b").matcher(term.strip()).find(),
                    "adds light a black wall gets too: " + term.strip());
        }
    }

    /**
     * The numbers are the ceiling of the Endeavour's bridge, read from a real client's pictures: her plates are 43 of
     * 255 and the seams between them 13 with no warp, and in transit the light map leaves a third of that.
     */
    @Test
    @DisplayName("the bore's light is seen on her dark plates too, and the seams between them stay dark")
    void lifted() throws IOException {
        String shader = read("warp_room.fsh");
        double plate = lit(shader, 43 * .32, 1.45);
        double seam = lit(shader, 13 * .32, 1.45);
        assertTrue(plate > 27, "a plate far from the screen: " + plate);
        assertTrue(plate / seam > 2.5, "it stands out from its seams: " + plate / seam);
        double near = lit(shader, 57 * .35, 6);
        assertTrue(near > 57 && near < 90, "a plate of the floor near the screen: " + near);
        assertEquals(lit("", 128, 5), lit(shader, 128, 5), 4, "what is bright by itself gets no more");
        assertTrue(shader.contains("+ LIFT * (1.0 - open) / (most + DARK)"), "what lit() works out, indoors");
    }

    /** One grey as the shader's last lines leave it, 0 to 255, by the numbers it has: none of them is no lift at all. */
    private static double lit(String shader, double grey, double glow) {
        double own = Math.pow(grey / 255, 2.2);
        double added = own * glow * (1 + number(shader, "LIFT") / (own + number(shader, "DARK") + 1e-9));
        added /= 1 + .6 * added;
        return 255 * Math.pow(own + added * (1 - own), 1 / 2.2);
    }

    private static double number(String shader, String name) {
        Matcher found = Pattern.compile("const float " + name + " = ([0-9.]+);").matcher(shader);
        return found.find() ? Double.parseDouble(found.group(1)) : 0;
    }

    /**
     * The four places the game itself is touched: the light map, the view's tilt, the field of view and the far plane.
     * That the hooks in them are reached is {@link WarpHooksTest}'s.
     */
    @Test
    @DisplayName("the mixins that sink the rooms and move the view are packed with the client")
    void hooks() throws IOException {
        try (InputStream in = WarpSkyShaderResourceTest.class.getResourceAsStream("/voidcraft.client.mixins.json")) {
            assertNotNull(in);
            String mixins = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            for (String mixin : List.of("LightTextureWarpMixin", "GameRendererFlakKickMixin", "GameRendererFovMixin",
                    "GameRendererFarPlaneMixin")) {
                assertTrue(mixins.contains("\"" + mixin + "\""), mixin);
            }
        }
    }
}
