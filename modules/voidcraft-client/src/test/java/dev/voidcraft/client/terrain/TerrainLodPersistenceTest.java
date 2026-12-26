package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodMesh.Material;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Vertex;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainLodPersistenceTest {
    @TempDir
    Path directory;

    @Test
    void compressedTilesSurviveReopenAndAreIsolatedByWorldAndRevision() {
        Tile tile = new Tile(-512, 1024, 512);
        TerrainLodMesh original = TerrainLodMesh.build(tile, (x, z) -> new Sample(71.5f, 0x66aa44, Material.GRASS));
        Path world = directory.resolve("world-one").resolve("overworld");
        long bytes = new TerrainMeshStore(world).write(tile, 112, original);
        assertTrue(bytes > 0 && bytes < original.count() * 20);

        TerrainMeshStore reopened = new TerrainMeshStore(world);
        TerrainLodMesh restored = reopened.read(tile, 112);
        assertNotNull(restored);
        assertEquals(vertices(original), vertices(restored));
        assertEquals(original.top(), restored.top());
        assertEquals(original.bottom(), restored.bottom());
        assertNull(reopened.read(tile, 113));
        assertNull(new TerrainMeshStore(directory.resolve("world-two").resolve("overworld")).read(tile, 112));
        assertNull(new TerrainMeshStore(directory.resolve("world-one").resolve("nether")).read(tile, 112));
    }

    @Test
    void malformedOrInterruptedTilesAreMissesAndCanBeRebuilt() throws Exception {
        TerrainMeshStore store = new TerrainMeshStore(directory);
        Tile tile = new Tile(0, 0, 32);
        TerrainLodMesh mesh = TerrainLodMesh.build(tile, (x, z) -> new Sample(65, 0x44aa33, Material.GRASS));
        Path record = directory.resolve("0_0_32.tile");
        Files.write(record, new byte[] { 1, 2, 3 });
        Files.write(directory.resolve("mesh-interrupted.tmp"), new byte[] { 1 });
        assertNull(store.read(tile, 1));
        assertTrue(store.write(tile, 1, mesh) > 0);
        byte[] full = Files.readAllBytes(record);
        Files.write(record, java.util.Arrays.copyOf(full, full.length - 5));
        assertNull(store.read(tile, 1));
        assertTrue(store.write(tile, 2, mesh) > 0);
        assertEquals(vertices(mesh), vertices(store.read(tile, 2)));
    }

    @Test
    void aSpeculativeReadDoesNotKeepAnUnusedRecordAheadOfDemandedTerrain() throws Exception {
        TerrainMeshStore store = new TerrainMeshStore(directory);
        Tile tile = new Tile(0, 0, 512, true);
        TerrainLodMesh mesh = TerrainLodMesh.build(tile, (x, z) -> new Sample(65, 0x44aa33, Material.GRASS));
        store.write(tile, 1, mesh);
        Path record = directory.resolve("0_0_512_coverage.tile");
        FileTime old = FileTime.fromMillis(1000);
        Files.setLastModifiedTime(record, old);

        assertNotNull(store.read(tile, 1, false));
        assertEquals(old, Files.getLastModifiedTime(record));
        assertNotNull(store.read(tile, 1, true));
        assertTrue(Files.getLastModifiedTime(record).compareTo(old) > 0);
    }

    @Test
    void biomeAlphaDoesNotInvalidateExistingCompressedTerrain() throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        try (var data = new java.io.DataOutputStream(out)) {
            data.writeShort(3);
            for (int x = 0; x < 3; x++) {
                data.writeShort(x);
                data.writeFloat(63);
                data.writeShort(0);
                data.writeInt(0xff33aa55);
                data.writeInt(63);
                data.writeInt(0);
            }
        }
        try (var stream = new java.io.DataInputStream(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            TerrainLodMesh restored = TerrainLodMesh.read(stream, 16);
            assertEquals(3, restored.count());
            assertTrue(vertices(restored).stream().allMatch(vertex -> vertex.rgb() == 0x33aa55));
        }
    }

    @Test
    void higherAltitudeExpandsCoverageAndKeepsAnAlignedCoarseFallback() {
        assertEquals(96, TerrainLodPlan.coverageChunks(8, 128, 0));
        assertEquals(112, TerrainLodPlan.coverageChunks(8, 128, 257));
        assertEquals(128, TerrainLodPlan.coverageChunks(8, 128, 680));
        assertEquals(128, TerrainLodPlan.coverageChunks(8, 128, 4000));
        assertEquals(64, TerrainLodPlan.minimumTileSize(2200));
        TerrainLodPlan plan = TerrainLodPlan.around(1, -1, 8, 128, 64);
        for (var region : plan.regions()) {
            for (var section : region.sections()) {
                assertTrue(plan.requests().indexOf(region.root()) <= plan.requests().indexOf(section.parent()));
                assertTrue(plan.requests().containsAll(section.leaves()));
            }
        }
    }

    private static List<Vertex> vertices(TerrainLodMesh mesh) {
        var vertices = new ArrayList<Vertex>();
        mesh.visit(vertices::add);
        return vertices;
    }
}
