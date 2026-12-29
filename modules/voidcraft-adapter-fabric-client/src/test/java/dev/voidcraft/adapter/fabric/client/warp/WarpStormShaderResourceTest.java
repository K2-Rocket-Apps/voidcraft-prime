package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Turbulence's four shaders, as packed: every uniform their programs read is declared in their definition, every one
 * {@link WarpStorm} sets is declared (an undeclared one is set on nothing and stays at zero), each takes the vertex
 * format {@link WarpShaders} loads it with, and each declares the blend its draw expects. No GL.
 */
class WarpStormShaderResourceTest {

    /** What WarpStorm.all and WarpStorm.storm set on every sky of it. */
    private static final Set<String> SKY = Set.of("ModelViewMat", "ProjMat", "Right", "Up", "Ahead", "Time", "Alpha",
            "Storm", "Front", "Flash", "Clear");

    private static Set<String> sky(String... more) {
        Set<String> all = new java.util.HashSet<>(SKY);
        all.addAll(List.of(more));
        return all;
    }

    @Test
    void theIonStormDeclaresWhatItReadsAndIsSet() throws IOException {
        WarpModelShaderResourceTest.check("warp_storm", sky("Bend"));
    }

    @Test
    void theBuckledTunnelDeclaresWhatItReadsAndIsSet() throws IOException {
        WarpModelShaderResourceTest.check("warp_tunnel_buckled", sky("Eye", "Winding", "End"));
    }

    @Test
    void theRapidsDeclareWhatTheyReadAndAreSet() throws IOException {
        Set<String> set = sky("Eye", "Bend", "Broke", "Next");
        set.remove("Flash");
        WarpModelShaderResourceTest.check("warp_rapids", set);
    }

    /** The rapids have no flash of their own: their storm is set with none, which sets nothing undeclared. */
    @Test
    void theRapidsAreSetNoFlash() throws IOException {
        String source = Files.readString(Path.of("modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft"
                + "/adapter/fabric/client/warp/WarpStorm.java"));
        int at = source.indexOf("static void rapids(");
        assertTrue(at >= 0, "WarpStorm.rapids is where it was");
        int storm = source.indexOf("storm(shader,", at);
        String call = source.substring(storm, source.indexOf(';', storm));
        assertTrue(call.contains("Double.NaN"), "the rapids' storm is set without a flash: " + call);
        assertTrue(source.contains("if (!Double.isNaN(flash))"), "and storm sets no Flash when it has none");
    }

    @Test
    void theStruckBubbleDeclaresWhatItReadsAndIsSet() throws IOException {
        WarpModelShaderResourceTest.check("warp_wall_struck", Set.of("ModelViewMat", "ProjMat", "Center", "AxisX",
                "AxisY", "AxisZ", "Time", "Alpha", "Inside", "Col", "Storm", "Blow0", "Blow1", "Blow2", "Power"));
    }

    /** WarpShaders loads all four with {@code DefaultVertexFormat.POSITION}, and WarpGpu's ball is built in it. */
    @Test
    void eachTakesPositionsOnly() throws IOException {
        for (String shader : List.of("warp_storm", "warp_tunnel_buckled", "warp_rapids", "warp_wall_struck")) {
            List<String> attributes = new ArrayList<>();
            for (JsonElement a : json(shader).getAsJsonArray("attributes")) {
                attributes.add(a.getAsString());
            }
            assertEquals(List.of("Position"), attributes, shader);
        }
    }

    /**
     * The skies and the bubble are drawn after {@code WarpGpu.declareBlend} (or {@code additive}), which only works
     * when the definition's own blend is the declared one; the rapids are premultiplied and bring their own.
     */
    @Test
    void eachDeclaresTheBlendItsDrawExpects() throws IOException {
        for (String shader : List.of("warp_storm", "warp_tunnel_buckled", "warp_wall_struck")) {
            JsonObject blend = json(shader).getAsJsonObject("blend");
            assertEquals("add", blend.get("func").getAsString(), shader);
            assertEquals("srcalpha", blend.get("srcrgb").getAsString(), shader);
            assertEquals("1-srcalpha", blend.get("dstrgb").getAsString(), shader);
        }
        JsonObject rapids = json("warp_rapids").getAsJsonObject("blend");
        assertEquals("one", rapids.get("srcrgb").getAsString(), "its colour is already multiplied by its alpha");
        assertEquals("1-srcalpha", rapids.get("dstrgb").getAsString());
    }

    private static JsonObject json(String shader) throws IOException {
        return JsonParser.parseString(WarpModelShaderResourceTest.read(shader + ".json")).getAsJsonObject();
    }
}
