package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.hologram.HologramModel;
import dev.voidcraft.client.schematic.hologram.HologramVertices;
import dev.voidcraft.client.schematic.hologram.HullDecks;
import dev.voidcraft.client.schematic.hologram.HullMesher;
import dev.voidcraft.client.schematic.hologram.HullScan;
import dev.voidcraft.client.schematic.hologram.HullVoxels;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The USS Cosco on the Master Systems Display (ADR-0084), from the blocks her generator actually emits:
 * read through the hologram's own bounded scan, greedy-meshed at one block a cell, every exposed face
 * covered once, inside the GPU budget, her decks found. It prints what it measured so a run leaves a
 * record: the owner's complaint was that at the old 24,576-face budget she was drawn from 4- and 8-block
 * cells as a few white blobs.
 */
class CoscoHologramTest {

    private static final java.util.Map<CoscoBlocks.Block, SchematicPalette.Family> FAMILIES =
            new java.util.EnumMap<>(CoscoBlocks.Block.class);

    /** A capital hull meshes at one block a cell inside the budget, every exposed face exactly once. */
    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void aCapitalHullAtOneBlock(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        BlockRegion bounds = raster.hull.bounds();
        HullScan scan = new HullScan(bounds, null);
        int frames = 0;
        int most = 0;
        long scanNanos = 0;
        while (!scan.done()) {
            long started = System.nanoTime();
            int spent = scan.step((sx, sy, sz, codes, facings) -> read(raster, sx, sy, sz, codes, facings), 262_144,
                    () -> false);
            scanNanos += System.nanoTime() - started;
            most = Math.max(most, spent);
            frames++;
        }
        assertTrue(most <= 262_144);
        HullScan.Result result = scan.result();
        HullVoxels voxels = result.voxels();
        assertEquals(raster.emitted, voxels.occupiedCount(), "every block she emits is read");

        HologramModel model = new HologramModel();
        List<HologramModel.Job> jobs = model.accept(result);
        HullMesher.Scratch scratch = new HullMesher.Scratch();
        long started = System.nanoTime();
        long quads = 0;
        long edges = 0;
        long area = 0;
        long bytes = 0;
        long worstRegion = 0;
        for (HologramModel.Job job : jobs) {
            long regionStarted = System.nanoTime();
            HullMesher.RegionMesh mesh = HullMesher.mesh(job.voxels(), job.cellSize(), job.regionX(), job.regionY(),
                    job.regionZ(), scratch);
            worstRegion = Math.max(worstRegion, System.nanoTime() - regionStarted);
            quads += mesh.quads().length;
            edges += mesh.edges().length;
            bytes += HologramVertices.faceBytes(mesh) + HologramVertices.edgeBytes(mesh);
            for (long quad : mesh.quads()) {
                area += (long) HullMesher.quadWidth(quad) * HullMesher.quadHeight(quad);
            }
            model.complete(job, HologramModel.charge((long) mesh.quads().length + mesh.edges().length));
        }
        long meshMillis = (System.nanoTime() - started) / 1_000_000;
        assertEquals(List.of(), model.settle(), "she fits the budget at one block a cell");
        assertTrue(model.ready());
        assertEquals(1, model.cellSize());
        assertEquals(exposedFaces(voxels), area, "the quads cover exactly her exposed faces");
        HullDecks decks = HullDecks.of(voxels.layerCounts());
        System.out.printf("[%s-hologram] %d blocks over %s: read in %d frames (at most %d cells, %.0f ms in all);"
                + " voxels %.2f MB; %d regions greedy-meshed on one thread in %d ms (worst region %.1f ms):"
                + " %d exposed faces -> %d quads, %d edges, %.1f MB of vertices; %d decks%n",
                profile.id(), voxels.occupiedCount(), bounds, frames, most, scanNanos / 1.0e6,
                voxels.memoryBytes() / 1.0e6, jobs.size(), meshMillis, worstRegion / 1.0e6, area, quads, edges,
                bytes / 1.0e6, decks.count());
        assertTrue(voxels.memoryBytes() < 8L * 1024 * 1024, "her store is a few megabytes");
        assertTrue(decks.count() >= HullExpectations.of(profile).minDecks(), "her decks are found: " + decks);
    }

    private static boolean read(CoscoRaster raster, int sx, int sy, int sz, byte[] codes, byte[] facings) {
        boolean any = false;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int wx = sx * 16 + x;
                    int wy = sy * 16 + y;
                    int wz = sz * 16 + z;
                    CoscoBlocks.Block block = raster.at(wx, wy, wz);
                    int i = HullVoxels.localIndex(x, y, z);
                    if (block == null) {
                        codes[i] = 0;
                        continue;
                    }
                    // Resolved once a block type, as the client resolves it once a block state.
                    SchematicPalette.Family family = FAMILIES.computeIfAbsent(block, type -> {
                        BlockTypeId id = type.id();
                        return SchematicPalette.familyOf(id.namespace(), id.path());
                    });
                    codes[i] = (byte) (family.ordinal() + 1);
                    BlockFacing facing = raster.facingAt(wx, wy, wz);
                    if (facing != null) {
                        facings[i] = (byte) (facing.ordinal() + 1);
                    }
                    any = true;
                }
            }
        }
        return any;
    }

    private static long exposedFaces(HullVoxels voxels) {
        long faces = 0;
        for (int x = 0; x < voxels.sizeX(); x++) {
            for (int y = 0; y < voxels.sizeY(); y++) {
                for (int z = 0; z < voxels.sizeZ(); z++) {
                    if (!voxels.occupied(x, y, z)) {
                        continue;
                    }
                    for (BlockFacing side : BlockFacing.values()) {
                        if (!voxels.occupied(x + side.stepX(), y + side.stepY(), z + side.stepZ())) {
                            faces++;
                        }
                    }
                }
            }
        }
        return faces;
    }
}
