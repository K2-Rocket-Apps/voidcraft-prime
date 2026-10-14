package dev.voidcraft.adapter.fabric.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The sculpted hull's wedges (scripts/render-hull-shapes.py) pass the mesh loader's own checks. */
class HullShapeMeshTest {

    @Test
    void everyWedgeIsAValidMeshWithATrueSlope() throws IOException {
        for (String name : new String[] {"hull_slope", "hull_slope_inverted", "canopy_slope"}) {
            String path = "/assets/voidcraft/models/block/" + name + ".json";
            try (InputStream in = HullShapeMeshTest.class.getResourceAsStream(path)) {
                assertTrue(in != null, "missing " + path);
                StaticMeshData mesh = StaticMeshData.parse(
                        JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                                .getAsJsonObject());
                assertEquals(6, mesh.vertices().size(), name);
                assertEquals(5, mesh.faces().size(), name + ": a base, a back, a slope and two side triangles");
                assertEquals(2, mesh.faces().stream().filter(face -> face.vertices().size() == 3).count(), name);
            }
        }
    }
}
