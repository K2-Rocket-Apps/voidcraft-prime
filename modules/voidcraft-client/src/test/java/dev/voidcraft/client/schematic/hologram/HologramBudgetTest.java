package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hologram's bounded cost at the Cosco's size (ADR-0084), in the instrument style every Voidcraft
 * benchmark uses: it asserts the bounded work — cells read a frame, primitives kept — and a generous time
 * ceiling, and prints the timings it saw so a run on real hardware leaves a record. The fixture is a
 * million-block decked hull over the Cosco's own 266 &times; 156 &times; 523 extent; the real Cosco is
 * measured by {@code CoscoHologramTest}.
 */
class HologramBudgetTest {

    /** The most the whole off-thread mesh of a million-block hull may take on the slowest machine we run. */
    private static final long MESH_CEILING_MILLIS = 30_000;

    @Test
    @DisplayName("a million-block Cosco-sized hull: bounded frames of scan, then meshed off-thread at one block")
    void coscoSizedHull() throws Exception {
        BlockRegion extent = HullFixtures.coscoExtent();
        HullFixtures.Shape shape = HullFixtures.coscoLike();
        HullScan scan = new HullScan(extent, null);
        int frames = 0;
        int most = 0;
        while (!scan.done()) {
            int spent = scan.step(HullFixtures.reader(shape, (x, y, z) -> 0), 262_144, () -> false);
            most = Math.max(most, spent);
            frames++;
        }
        assertTrue(most <= 262_144, "a frame read " + most + " cells");
        HullScan.Result result = scan.result();
        HullVoxels voxels = result.voxels();
        assertTrue(voxels.occupiedCount() > 800_000, "about a million blocks: " + voxels.occupiedCount());

        HologramModel model = new HologramModel();
        List<HologramModel.Job> jobs = model.accept(result);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        long started = System.nanoTime();
        long quads = 0;
        long edges = 0;
        long bytes = 0;
        try {
            List<Future<HullMesher.RegionMesh>> meshes = new java.util.ArrayList<>();
            ThreadLocal<HullMesher.Scratch> scratch = ThreadLocal.withInitial(HullMesher.Scratch::new);
            for (HologramModel.Job job : jobs) {
                meshes.add(workers.submit(() -> HullMesher.mesh(job.voxels(), job.cellSize(), job.regionX(),
                        job.regionY(), job.regionZ(), scratch.get())));
            }
            for (int i = 0; i < jobs.size(); i++) {
                HullMesher.RegionMesh mesh = meshes.get(i).get();
                quads += mesh.quads().length;
                edges += mesh.edges().length;
                bytes += HologramVertices.faceBytes(mesh) + HologramVertices.edgeBytes(mesh);
                assertTrue(model.complete(jobs.get(i), HologramModel.charge((long) mesh.quads().length
                        + mesh.edges().length)));
            }
        } finally {
            workers.shutdown();
        }
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertEquals(List.of(), model.settle(), "it fits the budget at one block a cell");
        assertTrue(model.ready());
        assertEquals(1, model.cellSize());
        System.out.printf("[hologram-budget] cosco-sized: %d blocks read in %d frames (at most %d cells a frame);"
                + " %d regions meshed on 2 threads in %d ms: %d quads, %d edges, %.1f MB of vertices;"
                + " voxels %.2f MB%n", voxels.occupiedCount(), frames, most, jobs.size(), millis, quads, edges,
                bytes / 1.0e6, voxels.memoryBytes() / 1.0e6);
        assertTrue(millis < MESH_CEILING_MILLIS, "meshing took " + millis + " ms");
        assertTrue(quads + edges <= HologramModel.MAX_PRIMITIVES);
    }

    @Test
    @DisplayName("the worst hull there is — a checkerboard — is coarsened until it fits, never drawn over budget")
    void checkerboardIsBounded() {
        BlockRegion extent = HullFixtures.box(0, 0, 0, 191, 127, 191);
        HullScan.Result result = HullScanTest.scanAll(extent, (x, y, z) -> (x + y + z) % 2 == 0 ? HullFixtures.HULL
                : 0, null);
        HologramModel model = new HologramModel();
        HullMesher.Scratch scratch = new HullMesher.Scratch();
        List<HologramModel.Job> jobs = model.accept(result);
        long started = System.nanoTime();
        while (!jobs.isEmpty()) {
            for (HologramModel.Job job : jobs) {
                HullMesher.RegionMesh mesh = HullMesher.mesh(job.voxels(), job.cellSize(), job.regionX(),
                        job.regionY(), job.regionZ(), scratch);
                model.complete(job, HologramModel.charge((long) mesh.quads().length + mesh.edges().length));
            }
            jobs = model.settle();
        }
        System.out.printf("[hologram-budget] checkerboard 192x128x192: settled at %d-block cells, %d primitives,"
                + " %d ms%n", model.cellSize(), model.totalPrimitives(), (System.nanoTime() - started) / 1_000_000);
        assertTrue(model.ready());
        assertTrue(model.cellSize() > 1, "it had to coarsen");
        assertTrue(model.totalPrimitives() <= HologramModel.MAX_PRIMITIVES);
    }
}
