package dev.voidcraft.adapter.fabric.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.resources.ResourceLocation;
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

    /**
     * Every block or item model that carries a mesh is named by one of the indexes {@link StaticMeshModels} loads.
     * A mesh no index names is baked by vanilla as its empty parent and draws nothing, which no other check sees.
     */
    @Test
    void everyMeshModelIsNamedByAnOwnedIndex() throws IOException, URISyntaxException {
        Set<String> indexed = new HashSet<>();
        for (ResourceLocation index : StaticMeshModels.INDEXES) {
            JsonObject generated = JsonParser.parseString(read("/assets/voidcraft/" + index.getPath()))
                    .getAsJsonObject().getAsJsonObject("generated");
            indexed.addAll(generated.keySet());
        }
        URL anchor = HullShapeMeshTest.class.getResource("/assets/voidcraft/models/block/hull_slope.json");
        assertTrue(anchor != null, "the client's models are not on the test classpath");
        try (FileSystem jar = anchor.getProtocol().equals("jar")
                ? FileSystems.newFileSystem(anchor.toURI(), Map.of()) : null) {
            Path models = (jar == null ? Path.of(anchor.toURI()) : jar.provider().getPath(anchor.toURI()))
                    .getParent().getParent();
            int meshes = 0;
            for (String kind : List.of("block", "item")) {
                try (Stream<Path> files = Files.list(models.resolve(kind))) {
                    for (Path file : files.filter(path -> path.toString().endsWith(".json")).toList()) {
                        if (Files.readString(file).contains("\"voidcraft_mesh_v1\"")) {
                            meshes++;
                            String path = "models/" + kind + "/" + file.getFileName();
                            assertTrue(indexed.contains(path), path + " carries a mesh no owned index names");
                        }
                    }
                }
            }
            assertTrue(meshes >= 3, "found only " + meshes + " mesh models");
        }
    }

    private static String read(String path) throws IOException {
        try (InputStream in = HullShapeMeshTest.class.getResourceAsStream(path)) {
            assertTrue(in != null, "missing " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
