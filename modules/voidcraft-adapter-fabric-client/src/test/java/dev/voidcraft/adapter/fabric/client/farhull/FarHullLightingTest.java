package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.farhull.FarHullRenderer.Lighting;
import dev.voidcraft.adapter.fabric.client.space.SpaceSunlightPass;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Who lights a far hull, and that a far hull lit by both her own shader and the space sunlight pass is lit exactly
 * once. The two formulas are copied from the shaders, and the copies are checked against them word for word.
 */
class FarHullLightingTest {

    private static final Path PASS = Path.of("modules", "voidcraft-adapter-fabric-client", "src", "main", "java", "dev",
            "voidcraft", "adapter", "fabric", "client", "space", "SpaceSunlightPass.java");

    /** The sun's colour by day in the overworld; any will do, for the light only has to come out the same. */
    private static final float[] SUN = {1f, 0.96f, 0.88f};
    private static final float[] SHADE = {0.30f, 0.34f, 0.45f};
    /** What her own shader makes of them: the light the many small steps of a hull of whole blocks come to. */
    private static final float[] SOFT_SHADE = {0.40f, 0.41f, 0.46f};
    private static final double[] DISTANCES = {0, 448, 544, 640, 1000};

    // ---- who lights them ----

    @ParameterizedTest
    @CsvSource({
        // space, secondary, beyond, pass, lighting
        "false,false,false,false,OWN", "false,false,false,true,OWN", "false,false,true,false,OWN",
        "false,false,true,true,OWN", "false,true,false,false,OWN", "false,true,false,true,OWN",
        "false,true,true,false,OWN", "false,true,true,true,OWN",
        "true,false,false,false,NONE", "true,false,true,false,NONE", "true,true,false,false,NONE",
        "true,true,true,false,NONE",
        "true,true,false,true,FAR_ONLY", "true,true,true,true,FAR_ONLY",
        "true,false,true,true,OWN",
        "true,false,false,true,SHARED"})
    @DisplayName("Lighting.of for every case")
    void whoLights(boolean space, boolean secondary, boolean beyond, boolean pass, Lighting lighting) {
        assertEquals(lighting, Lighting.of(space, secondary, beyond, pass));
    }

    // ---- the copies ----

    private static final String[] FAR_LINES = {
        "float key = smoothstep(-0.06, 0.55, toSun) * Light.x;",
        "if (Light.z > 0.5) {",
        "float own = max(Share.w, smoothstep(Share.x, Share.y, away));",
        "vec3 light = mix(vec3(0.30, 0.34, 0.45), SunColor * 1.15, key);",
        "vec3 soft = mix(vec3(0.40, 0.41, 0.46), SunColor * 0.89, key);",
        "lit = skin * (Share.z > 0.5 ? soft / mix(light, vec3(1.0), own) : mix(vec3(1.0), soft, own));",
    };

    private static final String[] PASS_LINES = {
        "float weight = smoothstep(Params.y, Params.z, distance)"
                + " * (1.0 - smoothstep(Params.w * 0.7, Params.w, distance));",
        "float key = smoothstep(-0.06, 0.55, facing) * Params.x;",
        "vec3 shade = vec3(0.30, 0.34, 0.45);",
        "vec3 light = mix(shade, SunColor * 1.15, key);",
        "float glow = smoothstep(0.90, 1.0, max(colour.r, max(colour.g, colour.b))) * 0.65;",
        "vec3 lit = colour.rgb * light;",
        "fragColor = vec4(mix(colour.rgb, lit, weight * (1.0 - glow)), colour.a);",
    };

    @Test
    @DisplayName("the copies below are of the shaders as they are: change one and this fails until the other follows")
    void theCopiesAreOfTheShaders() throws IOException {
        inOrder("far_hull.fsh", FAR_LINES);
        inOrder("space_sunlight.fsh", PASS_LINES);
        String pass = Files.readString(PASS);
        assertTrue(pass.contains("private static final float NEAR_START = 7.0f;"), "near fade from 7 m");
        assertTrue(pass.contains("private static final float NEAR_END = 14.0f;"), "to 14 m");
        assertTrue(pass.contains("\"Params\").set((float) sun.visible(), NEAR_START, NEAR_END, FAR_END);"),
                "the pass is sent its fades as the copy has them");
        assertTrue(pass.contains("0.55f + 0.45f * ((rgb >> 16) & 0xFF) / 255.0f"), "the pass's sun colour");
    }

    private static void inOrder(String file, String[] lines) throws IOException {
        String source = FarHullShaderResourceTest.read(file);
        int at = 0;
        for (String line : lines) {
            int found = source.indexOf(line, at);
            assertTrue(found >= 0, file + " no longer says, in this order: " + line);
            at = found + line.length();
        }
    }

    @Test
    @DisplayName("the far fade in space_sunlight.fsh is where SpaceSunlightPass says it is")
    void theFadeAgrees() throws IOException {
        Matcher fade = Pattern.compile("smoothstep\\(Params\\.w \\* ([0-9.]+), Params\\.w, distance\\)")
                .matcher(FarHullShaderResourceTest.read("space_sunlight.fsh"));
        assertTrue(fade.find(), "the pass fades out from a share of Params.w to Params.w");
        assertEquals(SpaceSunlightPass.FAR_START, Float.parseFloat(fade.group(1)) * SpaceSunlightPass.FAR_END, 1e-3f);
        assertEquals(448f, SpaceSunlightPass.FAR_START, 1e-3f);
        assertEquals(640f, SpaceSunlightPass.FAR_END, 1e-3f);
    }

    private static float smoothstep(double a, double b, double x) {
        double t = Math.min(1, Math.max(0, (x - a) / (b - a)));
        return (float) (t * t * (3 - 2 * t));
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    /** far_hull.fsh in space: what a hull's skin is multiplied by. */
    private static float far(float[] share, double away, float light, float soft) {
        float own = Math.max(share[3], smoothstep(share[0], share[1], away));
        return share[2] > 0.5f ? soft / mix(light, 1f, own) : mix(1f, soft, own);
    }

    /** space_sunlight.fsh: what it makes of a colour, or the colour as it was where it does not run. */
    private static float pass(boolean runs, double distance, float colour, float light) {
        if (!runs) {
            return colour;
        }
        float weight = smoothstep(7.0, 14.0, distance)
                * (1f - smoothstep(0.7 * SpaceSunlightPass.FAR_END, SpaceSunlightPass.FAR_END, distance));
        float glow = smoothstep(0.90, 1.0, colour) * 0.65f;
        return mix(colour, colour * light, weight * (1f - glow));
    }

    private static float[] light(boolean lit) {
        float[] light = new float[3];
        for (int c = 0; c < 3; c++) {
            light[c] = lit ? SUN[c] * 1.15f : SHADE[c];
        }
        return light;
    }

    private static float[] soft(boolean lit) {
        float[] soft = new float[3];
        for (int c = 0; c < 3; c++) {
            soft[c] = lit ? SUN[c] * 0.89f : SOFT_SHADE[c];
        }
        return soft;
    }

    /** What a far hull of this skin comes to in the main view, her own shader and then the pass where it runs. */
    private static float seen(Lighting lighting, boolean passRuns, double distance, float skin, boolean lit, int c) {
        float light = light(lit)[c];
        return pass(passRuns, distance, skin * far(LitFarHullRenderer.share(lighting), distance, light, soft(lit)[c]),
                light);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("shared with the pass, far share times the pass is the full light at 448, 544, 640 and 1,000 m")
    void sharedIsLitOnce(boolean lit) {
        float skin = 0.4f;
        for (double distance : DISTANCES) {
            for (int c = 0; c < 3; c++) {
                float soft = soft(lit)[c];
                float full = distance < 14 ? pass(true, distance, skin * soft / light(lit)[c], light(lit)[c])
                        : skin * soft;
                assertEquals(full, seen(Lighting.SHARED, true, distance, skin, lit, c), 1e-4f,
                        (lit ? "lit" : "shaded") + " side at " + distance + " m, channel " + c);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("beyond the far plane the pass sees nothing, and her own shader gives the full light alone")
    void ownIsLitOnce(boolean lit) {
        for (double distance : new double[] {448, 544, 640, 1000, 5000}) {
            for (int c = 0; c < 3; c++) {
                assertEquals(0.4f * soft(lit)[c], seen(Lighting.OWN, false, distance, 0.4f, lit, c), 1e-4f);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("with the pass off she is unlit at every distance, as the ships beside her are")
    void noneIsUnlit(boolean lit) {
        for (double distance : DISTANCES) {
            for (int c = 0; c < 3; c++) {
                assertEquals(0.4f, seen(Lighting.NONE, false, distance, 0.4f, lit, c), 1e-6f);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("in a viewscreen she is unlit where the main view's pass would light the ships, and lit past it")
    void farOnly(boolean lit) {
        for (int c = 0; c < 3; c++) {
            float full = 0.4f * soft(lit)[c];
            assertEquals(0.4f, seen(Lighting.FAR_ONLY, false, 0, 0.4f, lit, c), 1e-6f);
            assertEquals(0.4f, seen(Lighting.FAR_ONLY, false, 448, 0.4f, lit, c), 1e-6f);
            assertEquals(full, seen(Lighting.FAR_ONLY, false, 640, 0.4f, lit, c), 1e-6f);
            assertEquals(full, seen(Lighting.FAR_ONLY, false, 1000, 0.4f, lit, c), 1e-6f);
            // At 640 m and beyond this is what the main view shows of her too.
            assertEquals(seen(Lighting.SHARED, true, 1000, 0.4f, lit, c), seen(Lighting.FAR_ONLY, false, 1000, 0.4f,
                    lit, c), 1e-6f);
        }
    }

    @Test
    @DisplayName("the shader is told the pass's own fade, and to share only when sharing")
    void shareUniform() {
        float[] shared = LitFarHullRenderer.share(Lighting.SHARED);
        assertEquals(SpaceSunlightPass.FAR_START, shared[0]);
        assertEquals(SpaceSunlightPass.FAR_END, shared[1]);
        assertEquals(1f, shared[2]);
        assertEquals(0f, shared[3]);
        assertEquals(1f, LitFarHullRenderer.share(Lighting.OWN)[3]);
        assertEquals(0f, LitFarHullRenderer.share(Lighting.OWN)[2]);
        assertEquals(0f, LitFarHullRenderer.share(Lighting.FAR_ONLY)[2]);
        assertEquals(0f, LitFarHullRenderer.share(Lighting.FAR_ONLY)[3]);
        assertEquals(SpaceSunlightPass.FAR_START, LitFarHullRenderer.share(Lighting.FAR_ONLY)[0]);
        float[] none = LitFarHullRenderer.share(Lighting.NONE);
        assertEquals(0f, none[2]);
        assertEquals(0f, none[3]);
        assertTrue(none[0] > 1.0e8f && none[1] > none[0], "no hull is ever that far off");
    }
}
