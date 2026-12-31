package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Checks far_hull's JSON against its GLSL and the code that feeds it, without an OpenGL context. */
class FarHullShaderResourceTest {

    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Pattern IN = Pattern.compile("(?m)^in (\\w+) (\\w+);");
    private static final Path RENDERER = Path.of("modules", "voidcraft-adapter-fabric-client", "src", "main", "java",
            "dev", "voidcraft", "adapter", "fabric", "client", "farhull", "LitFarHullRenderer.java");

    static String read(String name) throws IOException {
        String path = "/assets/voidcraft/shaders/core/" + name;
        try (InputStream stream = FarHullShaderResourceTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path + " must be packed into the client resources");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json() throws IOException {
        return JsonParser.parseString(read("far_hull.json")).getAsJsonObject();
    }

    @Test
    @DisplayName("the attributes are the vertex format's the code registers it with, in its order, and the GLSL's")
    void attributeOrder() throws IOException {
        List<String> listed = new ArrayList<>();
        json().getAsJsonArray("attributes").forEach(each -> listed.add(each.getAsString()));
        assertEquals(List.of("Position", "Color", "Normal"), listed);
        assertEquals(DefaultVertexFormat.POSITION_COLOR_NORMAL.getElementAttributeNames().stream()
                .filter(name -> !name.equals("Padding")).toList(), listed,
                "LitFarHullRenderer registers and uploads POSITION_COLOR_NORMAL");
        List<String> taken = new ArrayList<>();
        Matcher each = IN.matcher(read("far_hull.vsh"));
        while (each.find()) {
            taken.add(each.group(2));
        }
        assertEquals(listed, taken, "far_hull.vsh takes them in the same order");
        assertTrue(Pattern.compile("\"far_hull\"\\),\\s+DefaultVertexFormat\\.POSITION_COLOR_NORMAL")
                .matcher(Files.readString(RENDERER)).find(), "and the code registers it so");
    }

    @Test
    @DisplayName("every uniform the GLSL reads is in the JSON with its size, or it would silently stay zero")
    void uniformsWithTheirCounts() throws IOException {
        Map<String, Integer> read = new TreeMap<>();
        for (String stage : new String[] {"far_hull.vsh", "far_hull.fsh"}) {
            String source = read(stage);
            assertTrue(source.startsWith("#version 150"), stage);
            Matcher each = UNIFORM.matcher(source);
            while (each.find()) {
                read.put(each.group(2), switch (each.group(1)) {
                    case "float" -> 1;
                    case "vec2" -> 2;
                    case "vec3" -> 3;
                    case "vec4" -> 4;
                    case "mat4" -> 16;
                    default -> throw new AssertionError("unexpected type " + each.group());
                });
            }
        }
        Map<String, Integer> listed = new TreeMap<>();
        for (JsonElement each : json().getAsJsonArray("uniforms")) {
            JsonObject uniform = each.getAsJsonObject();
            int count = uniform.get("count").getAsInt();
            assertEquals(count, uniform.getAsJsonArray("values").size(), uniform.toString());
            assertEquals(count == 16 ? "matrix4x4" : "float", uniform.get("type").getAsString(), uniform.toString());
            listed.put(uniform.get("name").getAsString(), count);
        }
        assertEquals(0, json().getAsJsonArray("samplers").size());
        assertEquals(read, listed);
    }

    @Test
    @DisplayName("every uniform the code sets is one the shader declares, and every one it declares is set")
    void theCodeSetsEveryUniform() throws IOException {
        String source = Files.readString(RENDERER);
        TreeSet<String> set = new TreeSet<>(List.of("ModelViewMat", "ProjMat"));
        Matcher each = Pattern.compile("(?:safeGetUniform|vector)\\(\"(\\w+)\"").matcher(source);
        while (each.find()) {
            set.add(each.group(1));
        }
        TreeSet<String> declared = new TreeSet<>();
        for (JsonElement uniform : json().getAsJsonArray("uniforms")) {
            declared.add(uniform.getAsJsonObject().get("name").getAsString());
        }
        assertEquals(declared, set);
    }

    @Test
    @DisplayName("it declares vanilla's blend, so the game's own shaders after it find their blend unchanged")
    void vanillaBlend() throws IOException {
        JsonObject blend = json().getAsJsonObject("blend");
        assertNotNull(blend);
        assertEquals("add", blend.get("func").getAsString());
        assertEquals("srcalpha", blend.get("srcrgb").getAsString());
        assertEquals("1-srcalpha", blend.get("dstrgb").getAsString());
        assertEquals(3, blend.size(), "no separate alpha: vanilla's is not separate");
        assertTrue(read("far_hull.fsh").contains("fragColor = vec4(lit, 1.0);"),
                "opaque, so blending while it draws changes nothing");
    }
}
