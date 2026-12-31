package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The break-in's three shaders, as packed (ADR-0187): every uniform their programs read is declared, every one
 * {@link WarpBreachLook} sets is declared, each takes positions only and declares the blend it is drawn with. No GL.
 */
class WarpBreachShaderResourceTest {

    private static Set<String> set(String... names) {
        Set<String> all = new HashSet<>(Arrays.asList(names));
        all.addAll(List.of("ModelViewMat", "ProjMat", "Time", "Alpha"));
        return all;
    }

    private static Set<String> five(Set<String> all, String... names) {
        for (String name : names) {
            for (int i = 0; i < 5; i++) {
                all.add(name + i);
            }
        }
        return all;
    }

    @Test
    void theTornWallDeclaresWhatItReadsAndIsSet() throws IOException {
        WarpModelShaderResourceTest.check("warp_breach", five(set("Center", "AxisX", "AxisY", "AxisZ", "Inside",
                "Reveal", "Col", "Hot", "Holes", "CrackScale"), "At", "Of"));
    }

    @Test
    void theSharedStreamDeclaresWhatItReadsAndIsSet() throws IOException {
        WarpModelShaderResourceTest.check("warp_soak", five(set("At", "Bx", "By", "Bz", "Reach", "Ends", "Wide",
                "Guest", "Joiner", "Taper", "Sway", "Wind", "Ripple", "Knock", "Unit", "Inside", "Cold", "Bright"),
                "Meet", "Pull", "Soak"));
    }

    @Test
    void theBoredTunnelDeclaresWhatItReadsAndIsSet() throws IOException {
        WarpModelShaderResourceTest.check("warp_tunnel_bored", set("Right", "Up", "Ahead", "Eye", "Winding", "End",
                "Bore", "BoreFrom", "Open", "Seams", "Square"));
    }

    @Test
    void eachTakesPositionsAndDeclaresTheBlendItsDrawExpects() throws IOException {
        for (String shader : List.of("warp_breach", "warp_soak", "warp_tunnel_bored")) {
            JsonObject json = JsonParser.parseString(WarpModelShaderResourceTest.read(shader + ".json"))
                    .getAsJsonObject();
            assertEquals("[\"Position\"]", json.getAsJsonArray("attributes").toString(), shader);
            JsonObject blend = json.getAsJsonObject("blend");
            assertEquals("srcalpha", blend.get("srcrgb").getAsString(), shader);
            assertEquals("1-srcalpha", blend.get("dstrgb").getAsString(), shader);
        }
    }
}
