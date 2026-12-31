package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * warp_model and warp_lay, as packed: every uniform and sampler their programs read is declared in their definition
 * (a ShaderInstance only sets what it declares; an undeclared one stays at zero), and every one the Java sets exists.
 */
class WarpModelShaderResourceTest {

    private static final String ROOT = "/assets/voidcraft/shaders/core/";

    static String read(String name) throws IOException {
        try (InputStream stream = WarpModelShaderResourceTest.class.getResourceAsStream(ROOT + name)) {
            assertNotNull(stream, ROOT + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Set<String> declared(JsonObject json) {
        Set<String> names = new HashSet<>();
        for (String part : new String[] {"uniforms", "samplers"}) {
            if (json.has(part)) {
                for (JsonElement e : json.getAsJsonArray(part)) {
                    names.add(e.getAsJsonObject().get("name").getAsString());
                }
            }
        }
        return names;
    }

    private static Set<String> uniformsIn(String source) {
        Set<String> names = new HashSet<>();
        Matcher m = Pattern.compile("uniform\\s+\\w+\\s+(\\w+)").matcher(source);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    static void check(String shader, Set<String> setByJava) throws IOException {
        JsonObject json = JsonParser.parseString(read(shader + ".json")).getAsJsonObject();
        Set<String> declared = declared(json);
        Set<String> used = new HashSet<>();
        used.addAll(uniformsIn(read(json.get("vertex").getAsString().replace("voidcraft:", "") + ".vsh")));
        used.addAll(uniformsIn(read(json.get("fragment").getAsString().replace("voidcraft:", "") + ".fsh")));
        for (String name : used) {
            assertTrue(declared.contains(name), shader + " reads " + name + " but does not declare it");
        }
        for (String name : setByJava) {
            assertTrue(declared.contains(name), shader + ": the Java sets " + name + ", which is not declared");
        }
    }

    @Test
    void theModelDeclaresWhatItReads() throws IOException {
        check("warp_model", Set.of("Sampler0", "ModelViewMat", "ProjMat", "Here", "Center", "AxisX", "AxisY",
                "AxisZ", "Unit", "Time", "Key", "Side", "Rim", "ShockAt", "Shock", "Cut", "Gone"));
    }

    @Test
    void theLayDeclaresWhatItReads() throws IOException {
        check("warp_lay", Set.of("Hull", "HullDepth", "Depth", "Reach", "Amount"));
    }
}
