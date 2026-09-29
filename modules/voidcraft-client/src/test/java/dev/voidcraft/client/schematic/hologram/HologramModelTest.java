package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Which regions of the hologram's mesh are rebuilt, and when (ADR-0084): all of them once, none for an
 * unchanged hull, only those a change touches, never from a stale job, and all again from coarser cells
 * past the budget.
 */
class HologramModelTest {

    private static final BlockRegion EXTENT = HullFixtures.box(0, 0, 0, 199, 99, 299);

    @Test
    @DisplayName("the first scan meshes every region; the generation is ready when every one is back")
    void firstScanMeshesEverything() {
        HologramModel model = new HologramModel();
        HullFixtures.Shape shape = HullFixtures.random(1L, 0.2);
        List<HologramModel.Job> jobs = model.accept(HullScanTest.scanAll(EXTENT, shape, null));
        int[] regions = HullMesher.regionsOf(jobs.get(0).voxels(), 1);
        assertEquals(regions[0] * regions[1] * regions[2], jobs.size());
        assertFalse(model.ready());
        for (HologramModel.Job job : jobs) {
            assertTrue(model.complete(job, 10));
        }
        assertEquals(List.of(), model.settle());
        assertTrue(model.ready());
        assertEquals(10L * jobs.size(), model.totalPrimitives());
    }

    @Test
    @DisplayName("an unchanged rescan rebuilds nothing; a changed block rebuilds only the regions it touches")
    void rebuildsOnlyWhatIsDirty() {
        HologramModel model = new HologramModel();
        HullFixtures.Shape shape = HullFixtures.random(2L, 0.2);
        HullScan.Result first = HullScanTest.scanAll(EXTENT, shape, null);
        for (HologramModel.Job job : model.accept(first)) {
            model.complete(job, 1);
        }
        model.settle();
        long issued = model.issuedJobs();
        for (int pass = 0; pass < 5; pass++) {
            assertEquals(List.of(), model.accept(HullScanTest.scanAll(EXTENT, shape, model.voxels())),
                    "pass " + pass + " of an unchanged hull");
        }
        assertEquals(issued, model.issuedJobs(), "nothing was remeshed");
        // A block deep inside the first region: one section, one region.
        HullFixtures.Shape inner = flip(shape, 20, 20, 20);
        List<HologramModel.Job> jobs = model.accept(HullScanTest.scanAll(EXTENT, inner, model.voxels()));
        assertEquals(1, jobs.size());
        assertEquals(0, jobs.get(0).regionX());
        // A block on a region boundary (x = 64 starts the second region): both sides are rebuilt, since its
        // faces and edges belong to both.
        HullFixtures.Shape edge = flip(inner, 64, 20, 20);
        List<HologramModel.Job> boundary = model.accept(HullScanTest.scanAll(EXTENT, edge, model.voxels()));
        assertEquals(2, boundary.size());
    }

    @Test
    @DisplayName("a job issued again before it came back is stale, and its mesh is dropped")
    void staleJobsAreRefused() {
        HologramModel model = new HologramModel();
        HullFixtures.Shape shape = HullFixtures.random(3L, 0.2);
        List<HologramModel.Job> first = model.accept(HullScanTest.scanAll(EXTENT, shape, null));
        HullFixtures.Shape changed = flip(shape, 10, 10, 10);
        List<HologramModel.Job> again = model.accept(HullScanTest.scanAll(EXTENT, changed, model.voxels()));
        assertEquals(1, again.size());
        HologramModel.Job old = first.stream().filter(job -> job.region() == again.get(0).region()).findFirst()
                .orElseThrow();
        assertFalse(model.complete(old, 5), "the older version is stale");
        assertTrue(model.complete(again.get(0), 5));
    }

    @Test
    @DisplayName("a generation past the budget is meshed again from cells twice the size, and a new extent regrids")
    void budgetCoarsensAndExtentRegrids() {
        HologramModel model = new HologramModel();
        HullFixtures.Shape shape = HullFixtures.random(4L, 0.2);
        List<HologramModel.Job> jobs = model.accept(HullScanTest.scanAll(EXTENT, shape, null));
        long generation = model.generation();
        for (HologramModel.Job job : jobs) {
            model.complete(job, HologramModel.MAX_PRIMITIVES);
        }
        List<HologramModel.Job> coarse = model.settle();
        assertFalse(coarse.isEmpty());
        assertEquals(2, model.cellSize());
        assertEquals(generation + 1, model.generation());
        assertFalse(model.ready(), "the over-budget generation is never shown");
        coarse.forEach(job -> assertEquals(2, job.cellSize()));
        for (HologramModel.Job job : jobs) {
            assertFalse(model.complete(job, 1), "the old generation's jobs are stale");
        }
        for (HologramModel.Job job : coarse) {
            model.complete(job, 1);
        }
        model.settle();
        assertTrue(model.ready());
        assertFalse(model.overBudget());
        BlockRegion grown = HullFixtures.box(0, 0, 0, 209, 99, 299);
        List<HologramModel.Job> regrid = model.accept(HullScanTest.scanAll(grown, shape, model.voxels()));
        assertEquals(1, model.cellSize(), "a new extent starts again at one block a cell");
        assertEquals(generation + 2, model.generation());
        assertFalse(regrid.isEmpty());
    }

    private static HullFixtures.Shape flip(HullFixtures.Shape shape, int fx, int fy, int fz) {
        return (x, y, z) -> x == fx && y == fy && z == fz ? (shape.code(x, y, z) == 0 ? HullFixtures.HULL : 0)
                : shape.code(x, y, z);
    }
}
