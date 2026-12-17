package dev.voidcraft.client.terrain;

import dev.voidcraft.client.graphics.GraphicsSettings;
import dev.voidcraft.client.graphics.TerrainLodSettings;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Vertex;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainLodTest {
    @Test
    void adjacentFineAndCoarseEdgesFollowTheSameProfile() {
        var surface = (TerrainLodMesh.Surface) (x, z) -> new Sample(z * z + x, 0x779953);
        for (int size : new int[] {16, 32, 64, 128, 256, 512}) {
            Tile fine = new Tile(-16, -size, 16);
            Tile coarse = new Tile(0, -size, size);
            Map<Integer, Float> fineEdge = edge(TerrainLodMesh.build(fine, surface), 16);
            Map<Integer, Float> coarseEdge = edge(TerrainLodMesh.build(coarse, surface), 0);
            for (var vertex : fineEdge.entrySet()) {
                int z = vertex.getKey();
                Float coincident = coarseEdge.get(z);
                if (coincident != null) {
                    assertEquals(coincident, vertex.getValue(), 0.001);
                    continue;
                }
                int min = z / 16 * 16;
                float start = coarseEdge.get(min);
                float end = coarseEdge.get(min + 16);
                assertEquals(start + (end - start) * ((z - min) / 16f), vertex.getValue(), 0.001);
            }
        }
    }

    @Test
    void planUsesNonOverlappingLeavesAndRequestsParentsBeforeRefinements() {
        for (int vanilla : new int[] {8, 11}) {
            TerrainLodPlan plan = TerrainLodPlan.around(-31, 45, vanilla, 96);
            var occupied = new HashSet<Tile>();
            assertEquals(plan.requests().size(), new HashSet<>(plan.requests()).size());
            assertTrue(plan.regions().size() < plan.requests().size());
            for (int i = 0; i < plan.regions().size(); i++) {
                TerrainLodPlan.Region region = plan.regions().get(i);
                assertEquals(region.root(), plan.requests().get(i));
                for (Tile tile : region.leaves()) {
                    assertTrue(plan.requests().contains(tile));
                    for (int x = tile.x(); x < tile.x() + tile.blocks(); x += 16) {
                        for (int z = tile.z(); z < tile.z() + tile.blocks(); z += 16) {
                            assertTrue(occupied.add(new Tile(x, z, 16)));
                        }
                    }
                }
            }
            assertFalse(occupied.contains(new Tile(-31 * 16, 45 * 16, 16)));
            assertTrue(occupied.contains(new Tile((-31 + 60) * 16, 45 * 16, 16)));
        }
    }

    @Test
    void coarseMeshFitsTheVertexLimit() {
        var coarse = TerrainLodMesh.build(new Tile(0, 0, 512), (x, z) -> new Sample(70, 0x55aa55));
        assertEquals(TerrainLodMesh.MAX_VERTICES, coarse.count());
        assertEquals(70, coarse.bottom());
        assertEquals(70, coarse.top());
    }

    @Test
    void settingsPersistAndEnforceResourceCeilings(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("graphics.json");
        assertEquals(0, GraphicsSettings.load(file).terrainLod().chunks());
        var budget = new TerrainLodSettings(500, 0, 900, 80, 1);
        assertEquals(new TerrainLodSettings(192, 8, 6, 32, 128), budget);
        var saved = GraphicsSettings.defaults().withTerrainLod(budget).withMotes(false);
        saved.save(file);
        assertEquals(saved, GraphicsSettings.load(file));
    }

    @Test
    void graphicsFilesFromBeforeTheDutySettingKeepTheirTerrainBudgets(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("graphics.json");
        var original = new TerrainLodSettings(64, 24, 3, 9, 400);
        GraphicsSettings.defaults().withTerrainLod(original).save(file);
        String legacy = Files.readString(file).replaceAll(",\\s*\"samplingDutyPercent\": 35", "");
        Files.writeString(file, legacy);
        assertEquals(original, GraphicsSettings.load(file).terrainLod());
        assertEquals(10, new TerrainLodSettings(64, 24, 3, 9, 400, -4).withChunks(96).samplingDutyPercent());
    }

    private static Map<Integer, Float> edge(TerrainLodMesh mesh, int x) {
        Map<Integer, Float> edge = new TreeMap<>();
        mesh.visit((Vertex vertex) -> {
            if (vertex.x() == x) {
                edge.put(vertex.z(), vertex.y());
            }
        });
        return edge;
    }
}
