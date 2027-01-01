package dev.voidcraft.client.terrain;

import dev.voidcraft.client.graphics.GraphicsSettings;
import dev.voidcraft.client.graphics.TerrainLodSettings;
import dev.voidcraft.client.terrain.TerrainLodMesh.Material;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Vertex;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainLodTest {
    @Test
    void adjacentFineAndCoarseEdgesFollowTheSameProfile() {
        var surface = (TerrainLodMesh.Surface) (x, z) -> new Sample(z * z + x, 0x779953, Material.GRASS);
        for (int size : new int[] {16, 32, 64, 128, 256, 512}) {
            Tile fine = new Tile(-16, -size, 16);
            Tile coarse = new Tile(0, -size, size);
            Map<Integer, Float> fineEdge = edge(TerrainLodMesh.build(fine, surface), 16);
            Map<Integer, Float> coarseEdge = edge(TerrainLodMesh.build(coarse, surface), 0);
            assertSameProfile(fineEdge, coarseEdge);
        }
    }

    @Test
    void fineEdgesMeetCoarseEdgesPerpendicularToRootBoundaries() {
        var surface = (TerrainLodMesh.Surface) (x, z) -> new Sample(x * x + z * z, 0x779953, Material.GRASS);
        var coarse = TerrainLodMesh.build(new Tile(0, 0, 64), surface);
        var east = TerrainLodMesh.build(new Tile(64, 0, 16), surface);
        var south = TerrainLodMesh.build(new Tile(0, 64, 16), surface);
        assertSameProfile(edge(east, 0), edge(coarse, 64));
        assertSameProfile(edge(south, 0, false), edge(coarse, 64, false));
    }

    @Test
    void finerRootEdgeKeepsTheCoarserMaterialBlend() {
        var surface = (TerrainLodMesh.Surface) (x, z) -> z < 128
                ? new Sample(60, 0x446622, Material.GRASS) : new Sample(100, 0x88aacc, Material.SNOW);
        var fine = TerrainLodMesh.build(new Tile(-16, 48, 16), surface);
        boolean[] checked = {false};
        fine.visit(vertex -> {
            if (vertex.x() == 16 && vertex.z() == 16) {
                assertEquals(80, vertex.y());
                assertEquals(0x668877, vertex.rgb());
                assertEquals(32, vertex.materialsLow() & 63);
                assertEquals(32, vertex.materialsHigh() >> 12 & 63);
                checked[0] = true;
            }
        });
        assertTrue(checked[0]);
    }

    @Test
    void coverageRadiusCannotCrossTheClosestMissingTile() {
        Tile tile = new Tile(-512, 0, 512);
        assertEquals(0.0, tile.radialDistanceSquared(-0.5, 25.0));
        assertEquals(0.25, tile.radialDistanceSquared(0.5, 25.0));
        assertEquals(25.0, tile.radialDistanceSquared(3.0, 516.0));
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
            assertTrue(occupied.contains(new Tile(-31 * 16, 45 * 16, 16)));
            assertTrue(occupied.contains(new Tile((-31 + 60) * 16, 45 * 16, 16)));
        }
    }

    @Test
    void coarseCoverageUsesOnlyFortyOneColumns() {
        var columns = new HashSet<Long>();
        var coarse = TerrainLodMesh.build(new Tile(0, 0, 512), (x, z) -> {
            columns.add(((long) x << 32) | (z & 0xffffffffL));
            return new Sample(70, 0x55aa55, Material.GRASS);
        });
        assertEquals(41, columns.size());
        assertEquals(192, coarse.count());
        assertTrue(coarse.count() <= TerrainLodMesh.MAX_VERTICES);
        assertEquals(70, coarse.bottom());
        assertEquals(70, coarse.top());
    }

    @Test
    void coastalCoverageUsesAFinerGridWithoutExceedingTheVertexBudget() {
        var coast = TerrainLodMesh.build(new Tile(0, 0, 512), (x, z) -> x < 200
                ? new Sample(62, 0x555588, Material.WATER) : new Sample(70, 0x55aa55, Material.GRASS));
        assertEquals(768, coast.count());
        assertTrue(coast.count() <= TerrainLodMesh.MAX_VERTICES);
        var coverage = TerrainLodMesh.build(new Tile(0, 0, 512, true), (x, z) -> x < 200
                ? new Sample(62, 0x555588, Material.WATER) : new Sample(70, 0x55aa55, Material.GRASS));
        assertEquals(192, coverage.count());
        assertSameProfile(edge(coverage, 0), edge(coast, 0));
    }

    @Test
    void wideCoverageFitsTheDefaultDrawBudgetBeforeRefinement() {
        for (int vanilla : new int[] {8, 11}) {
            var plan = TerrainLodPlan.around(-34, 63, vanilla, 512, 64);
            var roots = plan.regions().stream().map(TerrainLodPlan.Region::root).toList();
            assertTrue(roots.size() < 256);
            var coverage = new HashSet<>(roots);
            assertEquals(roots, plan.requests().stream().filter(coverage::contains).toList());
            var nearChild = plan.regions().get(0).children().get(0).root();
            assertTrue(plan.requests().indexOf(nearChild) < plan.requests().indexOf(roots.get(roots.size() - 1)));
            assertEquals(plan.requests().size(), new HashSet<>(plan.requests()).size());
            var drawable = new ArrayList<Tile>();
            var uncovered = new ArrayList<Tile>();
            plan.selectReady(640, coverage::contains, drawable::add, uncovered::add);
            assertEquals(roots, drawable);
            assertTrue(uncovered.isEmpty());
            for (int x = -34 * 16 - 8192; x <= -34 * 16 + 8192; x += 256) {
                int at = x;
                int z = 63 * 16;
                assertTrue(drawable.stream().anyMatch(tile -> tile.distance(at, z) == 0));
            }
        }
    }

    @Test
    void tightWideDrawCeilingAvoidsRequestsThatWouldHaveNoDrawSlot() {
        var plan = TerrainLodPlan.around(0, 0, 8, 512, 64, true, 128);
        assertTrue(plan.regions().size() > 128);
        var roots = plan.regions().stream().map(TerrainLodPlan.Region::root).toList();
        assertEquals(roots.subList(0, 128), plan.requests());
        var drawable = new ArrayList<Tile>();
        var uncovered = new ArrayList<Tile>();
        plan.selectReady(128, new HashSet<>(plan.requests())::contains, drawable::add, uncovered::add);
        assertEquals(plan.requests(), drawable);
        assertEquals(roots.subList(128, roots.size()), uncovered);
    }

    @Test
    void aServerCapCanExcludeTheRootAndOneOuterSectionWithoutHidingTheInnerSections() {
        double x = 0.5;
        double z = -77.5;
        int maximum = 24;
        int chunks = TerrainLodPlan.coverageChunks(10, maximum, 117);
        var plan = TerrainLodPlan.around(0, -5, 10, chunks);
        var ready = new HashSet<Tile>();
        for (Tile tile : plan.requests()) {
            double dx = tile.x() + tile.blocks() / 2.0 - x;
            double dz = tile.z() + tile.blocks() / 2.0 - z;
            if (Math.hypot(dx, dz) <= maximum * 16) {
                ready.add(tile);
            }
        }
        var drawn = new ArrayList<Tile>();
        var missing = new ArrayList<Tile>();
        plan.selectReady(640, ready::contains, drawn::add, missing::add);
        assertTrue(ready.containsAll(drawn));
        assertTrue(drawn.size() <= 640);
        assertTrue(drawn.stream().anyMatch(tile -> tile.z() >= 0));
        // All the leaves inside the view can be ready even when their parent's centre is out of range.
        assertTrue(missing.isEmpty());
        drawn.clear();
        ready.removeIf(tile -> tile.blocks() < 256);
        plan.selectReady(640, ready::contains, drawn::add, missing::add);
        assertTrue(ready.containsAll(drawn));
        assertTrue(drawn.stream().anyMatch(tile -> tile.z() >= 0));
        assertEquals(2, missing.size());
        for (Tile hole : missing) {
            assertTrue(hole.radialDistanceSquared(x, z) > (double) plan.overlap() * plan.overlap(), hole.toString());
        }
    }

    @Test
    void aPartialRegionCannotDisplaceItsReadyParentOrExceedItsDrawSlots() {
        var plan = TerrainLodPlan.around(0, 0, 10, 24);
        var first = plan.regions().get(0);
        var section = first.sections().get(0).parent();
        var ready = new HashSet<>(List.of(section, first.root()));
        var drawn = new ArrayList<Tile>();
        var missing = new ArrayList<Tile>();
        plan.selectReady(640, ready::contains, drawn::add, missing::add);
        assertEquals(List.of(first.root()), drawn);
        ready.remove(first.root());
        drawn.clear();
        missing.clear();
        plan.selectReady(plan.regions().size(), ready::contains, drawn::add, missing::add);
        assertTrue(drawn.isEmpty());
        assertTrue(missing.contains(first.root()));
    }

    @Test
    void wideParentRemainsUntilEveryQuadrantIsReadyAndFits() {
        var plan = TerrainLodPlan.around(0, 0, 8, 256, 64);
        var center = plan.regions().get(0);
        var children = center.children().stream().map(TerrainLodPlan.Region::root).toList();
        var ready = new HashSet<>(plan.regions().stream().map(TerrainLodPlan.Region::root).toList());
        var drawable = new ArrayList<Tile>();
        var missing = new ArrayList<Tile>();
        int coverage = plan.regions().size();
        assertEquals(4, children.size());
        ready.addAll(children.subList(0, 3));
        plan.selectReady(coverage + 3, ready::contains, drawable::add, missing::add);
        assertEquals(center.root(), drawable.get(0));
        assertEquals(coverage, drawable.size());
        ready.add(children.get(3));
        drawable.clear();
        plan.selectReady(coverage + 2, ready::contains, drawable::add, missing::add);
        assertEquals(center.root(), drawable.get(0));
        drawable.clear();
        plan.selectReady(coverage + 3, ready::contains, drawable::add, missing::add);
        assertEquals(children, drawable.subList(0, 4));
        assertEquals(coverage + 3, drawable.size());
        assertTrue(missing.isEmpty());
    }

    @Test
    void wideRootAndRefinedNeighborsShareThePerimeterVertices() {
        var surface = (TerrainLodMesh.Surface) (x, z) -> z % 256 < 128
                ? new Sample(62, 0x555588, Material.WATER) : new Sample(90, 0x55aa55, Material.GRASS);
        var wide = TerrainLodMesh.build(new Tile(-1024, 0, 1024, true), surface);
        var normal = TerrainLodMesh.build(new Tile(0, 0, 512, true), surface);
        var expected = new ArrayList<Vertex>();
        normal.visit(vertex -> {
            if (vertex.x() == 0) {
                expected.add(vertex);
            }
        });
        var actual = new HashSet<Vertex>();
        wide.visit(vertex -> {
            if (vertex.x() == 1024 && vertex.z() <= 512) {
                actual.add(new Vertex(0, vertex.y(), vertex.z(), vertex.rgb(), vertex.materialsLow(),
                        vertex.materialsHigh()));
            }
        });
        assertEquals(new HashSet<>(expected), actual);
        assertTrue(wide.count() < TerrainLodMesh.MAX_VERTICES);
    }

    @Test
    void settingsPersistAndEnforceResourceCeilings(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("graphics.json");
        assertEquals(0, GraphicsSettings.load(file).terrainLod().chunks());
        var budget = new TerrainLodSettings(900, 0, 900, 80, 1);
        assertEquals(new TerrainLodSettings(512, 8, 6, 32, 128), budget);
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

    private static void assertSameProfile(Map<Integer, Float> fine, Map<Integer, Float> coarse) {
        for (var vertex : fine.entrySet()) {
            int position = vertex.getKey();
            Float atPoint = coarse.get(position);
            if (atPoint != null) {
                assertEquals(atPoint, vertex.getValue(), 0.001);
                continue;
            }
            int min = coarse.keySet().stream().filter(value -> value < position).max(Integer::compareTo).orElseThrow();
            int max = coarse.keySet().stream().filter(value -> value > position).min(Integer::compareTo).orElseThrow();
            float start = coarse.get(min);
            float end = coarse.get(max);
            float expected = start + (end - start) * ((position - min) / (float) (max - min));
            assertEquals(expected, vertex.getValue(), 0.001);
        }
    }

    private static Map<Integer, Float> edge(TerrainLodMesh mesh, int x) {
        return edge(mesh, x, true);
    }

    private static Map<Integer, Float> edge(TerrainLodMesh mesh, int axis, boolean xAxis) {
        Map<Integer, Float> edge = new TreeMap<>();
        mesh.visit((Vertex vertex) -> {
            if ((xAxis ? vertex.x() : vertex.z()) == axis) {
                edge.put(xAxis ? vertex.z() : vertex.x(), vertex.y());
            }
        });
        return edge;
    }
}
