package dev.voidcraft.adapter.fabric.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * What of {@link LightLayer} can be checked without OpenGL: who drew into a view's light, the day, and the
 * composite.
 */
class LightLayerTest {

    private static final Path SOURCES = Path.of("modules", "voidcraft-adapter-fabric-client", "src", "main", "java");

    private final List<Throwable> shieldFailures = new ArrayList<>();
    private final List<Throwable> engineFailures = new ArrayList<>();
    private final Consumer<Throwable> shield = shieldFailures::add;
    private final Consumer<Throwable> engines = engineFailures::add;

    // ---- one view's light ----

    @Test
    @DisplayName("the first to draw in a view clears the light, the second adds to it, and it is laid over once")
    void bothOnce() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        assertTrue(book.draw("shield blur", "shield over", shield), "the first clears");
        assertFalse(book.draw("engine blur", "engine over", engines), "the second adds");
        LightLayer.Laying<String> laying = book.lay();
        assertNotNull(laying);
        assertEquals("engine over", laying.over(), "whoever drew last says how it is laid");
        assertEquals("engine blur", laying.blur());
        assertEquals(List.of(shield, engines), laying.drawers());
        assertNull(book.lay(), "laid over once per view, not once per renderer");
    }

    @Test
    @DisplayName("a view with only one of them is laid over with that one's shaders")
    void onlyOne() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        assertTrue(book.draw("engine blur", "engine over", engines));
        LightLayer.Laying<String> laying = book.lay();
        assertEquals("engine over", laying.over());
        assertEquals(List.of(engines), laying.drawers());
    }

    @Test
    @DisplayName("a view with neither lays nothing over")
    void neither() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        assertNull(book.lay());
    }

    @Test
    @DisplayName("a view that never reached its laying over leaves nothing for the next: it begins cleared")
    void anAbortedViewLeavesNothing() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        book.draw("shield blur", "shield over", shield);
        // The view ends without lay(): a failure in the nested render, say.
        book.begin();
        assertNull(book.lay(), "nothing of the last view is laid over this one");
        book.begin();
        assertTrue(book.draw("engine blur", "engine over", engines), "and whoever draws first clears again");
        assertEquals(List.of(engines), book.lay().drawers(),
                "the last view's drawer is not told of this one's failure");
    }

    @Test
    @DisplayName("a renderer that fails half way drops the light: what it half drew is not laid over")
    void aFailureDrops() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        book.draw("shield blur", "shield over", shield);
        book.drop();
        assertNull(book.lay());
        assertTrue(book.draw("engine blur", "engine over", engines), "the next to draw clears it");
        assertEquals(List.of(engines), book.lay().drawers());
    }

    @Test
    @DisplayName("a missing shader lays nothing over, and the light is still cleared for the next view")
    void aMissingShader() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        book.draw(null, "over", shield);
        assertNull(book.lay());
        assertTrue(book.draw("blur", "over", shield));
    }

    @Test
    @DisplayName("one drawer drawing twice is told of a failure once")
    void toldOnce() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        book.draw("blur", "over", shield);
        book.draw("blur", "over", shield);
        assertEquals(List.of(shield), book.lay().drawers());
    }

    @Test
    @DisplayName("a failure while laying over is told to everyone who drew in the view, so each falls back")
    void aFailureLayingOverIsTold() {
        LightLayer.Book<String> book = new LightLayer.Book<>();
        book.begin();
        book.draw("shield blur", "shield over", shield);
        book.draw("engine blur", "engine over", engines);
        IllegalStateException failure = new IllegalStateException("glow");
        book.lay().failed(failure);
        assertEquals(List.of(failure), shieldFailures);
        assertEquals(List.of(failure), engineFailures);
    }

    // ---- the day ----

    @ParameterizedTest
    @CsvSource({"true,1.0,1.0", "true,0.2,0.0", "true,0.5,0.5", "true,0.8,1.0", "true,0.0,0.0", "true,0.35,0.25",
        "false,1.0,0.0", "false,0.5,0.0", "true,NaN,0.0", "false,NaN,0.0"})
    @DisplayName("the day is 0 with no sky light, rises from the sky's floor of a fifth, and is 1 from 0.8 up")
    void day(boolean skyLight, float darkening, float day) {
        assertEquals(day, LightLayer.day(skyLight, darkening), 1.0e-6f);
    }

    // ---- the composite, mode 1 of shield_post.fsh ----

    private static String read(String name) throws IOException {
        String path = "/assets/voidcraft/shaders/core/" + name;
        try (InputStream stream = LightLayerTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The lines of shield_post.fsh's mode 1 that {@link #composite} copies, word for word. */
    private static final String[] COPIED = {
        "vec3 light = texture(Light, uv).rgb + texture(Near, uv).rgb * 0.38 + texture(Wide, uv).rgb * 0.42;",
        "float most = max(light.r, max(light.g, light.b));",
        "light = mix(light, vec3(most), smoothstep(2.0, 9.0, most) * 0.5);",
        "float behind = dot(texture(Scene, uv).rgb, vec3(0.2126, 0.7152, 0.0722));",
        "float day = max(Day * smoothstep(0.02, 0.22, behind), smoothstep(0.25, 0.70, behind));",
        "light *= 1.0 + 0.6 * day;",
        "most *= 1.0 + 0.6 * day;",
        "vec3 shown = 1.0 - exp(-light * 0.72);",
        "float thick = 1.0 - exp(-most * 2.6);",
        "vec3 body = mix(light / max(most, 1e-4), vec3(1.0), 0.10 + 0.90 * smoothstep(0.9, 5.0, most)) * thick;",
        "float dark = max(shown.r, max(shown.g, shown.b));",
        "fragColor = vec4(mix(shown, max(shown, body), day), mix(dark, thick, day));",
    };

    @Test
    @DisplayName("the copy below is of the shader as it is: change one and this fails until the other follows")
    void theCopyIsOfTheShader() throws IOException {
        String source = read("shield_post.fsh");
        int at = 0;
        for (String line : COPIED) {
            int found = source.indexOf(line, at);
            assertTrue(found >= 0, "shield_post.fsh no longer says, in this order: " + line);
            at = found + line.length();
        }
        // The blend it is laid over with: ONE, ONE_MINUS_SRC_ALPHA.
        JsonObject blend = JsonParser.parseString(read("shield_glow.json")).getAsJsonObject().getAsJsonObject("blend");
        assertEquals("1", blend.get("srcrgb").getAsString());
        assertEquals("1-srcalpha", blend.get("dstrgb").getAsString());
    }

    private static float smoothstep(float a, float b, float x) {
        float t = Math.min(1f, Math.max(0f, (x - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    /** Mode 1 of shield_post.fsh and its blend, for light {@code l} (light plus its glow) over scene {@code s}. */
    private static float[] composite(float[] l, float[] s, float dayUniform) {
        float[] light = l.clone();
        float most = Math.max(light[0], Math.max(light[1], light[2]));
        for (int c = 0; c < 3; c++) {
            light[c] = mix(light[c], most, smoothstep(2.0f, 9.0f, most) * 0.5f);
        }
        float behind = s[0] * 0.2126f + s[1] * 0.7152f + s[2] * 0.0722f;
        float day = Math.max(dayUniform * smoothstep(0.02f, 0.22f, behind), smoothstep(0.25f, 0.70f, behind));
        most *= 1f + 0.6f * day;
        float[] shown = new float[3];
        for (int c = 0; c < 3; c++) {
            light[c] *= 1f + 0.6f * day;
            shown[c] = 1f - (float) Math.exp(-light[c] * 0.72f);
        }
        float thick = 1f - (float) Math.exp(-most * 2.6f);
        float dark = Math.max(shown[0], Math.max(shown[1], shown[2]));
        float alpha = mix(dark, thick, day);
        float[] out = new float[4];
        for (int c = 0; c < 3; c++) {
            float body = mix(light[c] / Math.max(most, 1e-4f), 1f,
                    0.10f + 0.90f * smoothstep(0.9f, 5.0f, most)) * thick;
            float src = mix(shown[c], Math.max(shown[c], body), day);
            out[c] = src + s[c] * (1f - alpha);
        }
        out[3] = alpha;
        return out;
    }

    private static final float[][] SCENES = {{0, 0, 0}, {0.02f, 0.02f, 0.05f}, {0.2f, 0.25f, 0.3f},
        {0.5f, 0.7f, 0.95f}, {1, 1, 1}};
    private static final float[][] LIGHTS = {{0, 0, 0}, {0.05f, 0.1f, 0.4f}, {0.3f, 0.6f, 2.0f}, {4, 3, 1},
        {12, 14, 20}, {0, 0, 40}};

    @Test
    @DisplayName("where nothing shines the picture is left exactly as it was, by day and by night")
    void noLightLeavesThePixel() {
        for (float[] scene : SCENES) {
            for (float day : new float[] {0f, 0.5f, 1f}) {
                float[] out = composite(new float[] {0, 0, 0}, scene, day);
                for (int c = 0; c < 3; c++) {
                    assertEquals(scene[c], out[c], 1.0e-6f, "channel " + c + " of " + java.util.Arrays.toString(scene));
                }
                assertEquals(0f, out[3], 1.0e-6f);
            }
        }
    }

    @Test
    @DisplayName("alpha stays within 0 and 1, so what is behind is never added to nor made negative")
    void alphaWithinOne() {
        for (float[] scene : SCENES) {
            for (float[] light : LIGHTS) {
                for (float day : new float[] {0f, 0.25f, 0.5f, 1f}) {
                    float alpha = composite(light, scene, day)[3];
                    assertTrue(alpha >= 0f && alpha <= 1f, "alpha " + alpha);
                }
            }
        }
    }

    @Test
    @DisplayName("by day a strong light covers a bright sky: little of it shows through, and the colour is the light's")
    void byDayItCovers() {
        float[] sky = {0.5f, 0.7f, 0.95f};
        float[] blue = {0.1f, 0.2f, 0.8f};
        float[] day = composite(blue, sky, 1f);
        float[] night = composite(blue, new float[] {0, 0, 0}, 0f);
        assertTrue(day[3] > 0.95f, "covers: alpha " + day[3]);
        assertTrue(day[2] > day[0], "still blue, not burnt to the sky's white");
        assertTrue(night[3] < day[3], "at night over the dark it covers less");
    }

    // ---- what is laid over with ----

    @Test
    @DisplayName("every shader given to LightLayer to lay the light over declares the scene and the day it reads")
    void everyOverDeclaresSceneAndDay() throws IOException, ReflectiveOperationException {
        Pattern any = Pattern.compile("\\.light\\([^)]");
        Pattern call = Pattern.compile(
                "\\.light\\((\\w+)\\.get\\(Part\\.BLUR\\),\\s+(\\w+)\\.get\\(Part\\.(\\w+)\\),\\s+(\\w+)::failed\\)");
        Set<String> overs = new HashSet<>();
        int calls = 0;
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(each -> each.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                if (!source.contains("LightLayer")) {
                    continue;
                }
                Matcher all = any.matcher(source);
                while (all.find()) {
                    Matcher each = call.matcher(source);
                    assertTrue(each.find(all.start()) && each.start() == all.start(),
                            file + ": a call of LightLayer.light this check cannot read, at " + all.start());
                    assertEquals(each.group(1), each.group(2), "blur and over from one holder");
                    assertEquals(each.group(2), each.group(4), "and its failures told to it");
                    calls++;
                    Class<?> part = Class.forName(packageOf(source) + "." + each.group(2) + "$Part");
                    @SuppressWarnings({"unchecked", "rawtypes"})
                    Object constant = Enum.valueOf((Class) part, each.group(3));
                    var field = part.getDeclaredField("file");
                    field.setAccessible(true);
                    overs.add((String) field.get(constant));
                }
            }
        }
        assertEquals(5, calls,
                "the shield, the engines, the tractor beams, the charged hull and the transporter beams");
        for (String over : overs) {
            JsonObject json = JsonParser.parseString(read(over + ".json")).getAsJsonObject();
            Set<String> samplers = new HashSet<>();
            for (JsonElement sampler : json.getAsJsonArray("samplers")) {
                samplers.add(sampler.getAsJsonObject().get("name").getAsString());
            }
            Set<String> uniforms = new HashSet<>();
            for (JsonElement uniform : json.getAsJsonArray("uniforms")) {
                uniforms.add(uniform.getAsJsonObject().get("name").getAsString());
            }
            assertTrue(samplers.contains("Scene"), over + " declares Scene");
            assertTrue(uniforms.contains("Day"), over + " declares Day");
            String fragment = read(json.get("fragment").getAsString().replace("voidcraft:", "") + ".fsh");
            assertTrue(fragment.contains("uniform sampler2D Scene;") && fragment.contains("uniform float Day;"),
                    over + " reads them");
        }
    }

    private static String packageOf(String source) {
        Matcher found = Pattern.compile("(?m)^package ([\\w.]+);").matcher(source);
        assertTrue(found.find());
        return found.group(1);
    }

    /** A film of the game once read its frames before this light was laid over them: there was no beam in it. */
    @Test
    void whatReadsTheFinishedPictureComesAfterEveryLight() {
        List<String> order = new ArrayList<>();
        LightLayer.finished(context -> order.add("film"));
        LightLayer.drawsLast(context -> order.add("light"));
        WorldRenderEvents.LAST.register(context -> order.add("world"));
        WorldRenderEvents.LAST.invoker().onLast(null);
        assertEquals(List.of("world", "light", "film"), order);
    }
}
