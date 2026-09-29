package dev.voidcraft.client.schematic.hologram;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;

/**
 * Which parts of the hologram's mesh must be rebuilt, and when (ADR-0084).
 *
 * <p>The mesh is kept a region at a time ({@link HullMesher}). A finished scan is compared section by
 * section with the one before it ({@link HullScan}); this model turns the sections that changed into
 * the regions whose faces or edges they can touch — the region holding the section and any whose
 * one-cell halo reaches into it — and issues a meshing job for those alone. A scan that found nothing
 * changed issues nothing, so an unchanged hull is never remeshed however often it is read.
 *
 * <p><b>Staleness.</b> Every job carries its region's version and the model's generation. A region
 * issued again before its last job came back makes that job stale ({@link #complete} refuses it), so
 * an old mesh never overwrites a newer one. The generation moves when the region grid itself changes —
 * a new extent, or a new cell size — and the caller keeps drawing the last complete generation until
 * the new one is {@link #ready}.
 *
 * <p><b>The GPU budget.</b> A generation whose quads and edge segments add up past
 * {@link #MAX_PRIMITIVES} — each is four twenty-byte vertices, so the budget is 120 MB of vertex memory —
 * is not shown: the whole hull is meshed again from cells twice the size, down to
 * {@link HullMesher#MAX_CELL_SIZE}, and the display says at what detail it is drawn. Greedy meshing makes
 * this rare — the million-block Cosco is 296,631 quads and 424,277 edges at one block a cell — but a hull
 * built as a checkerboard is bounded all the same.
 *
 * <p>Not thread-safe: it lives on the render thread, and the jobs it issues carry a frozen store.
 */
public final class HologramModel {

    /** The most quads and edge segments one generation may hold before it is meshed from coarser cells. */
    public static final long MAX_PRIMITIVES = 1_500_000L;

    /**
     * The most one region may hold. A region past it is charged as the whole budget and more, so the hull
     * is meshed coarser at once, and its bytes are never written: a checkerboard region at one block a
     * cell is three quarters of a million quads, sixty megabytes of vertices nobody will draw.
     */
    public static final long MAX_REGION_PRIMITIVES = MAX_PRIMITIVES / 8;

    /**
     * What a region's mesh counts against the budget.
     *
     * @param primitives its quads and edge segments
     * @return that count, or more than the whole budget when the region alone is past
     *     {@link #MAX_REGION_PRIMITIVES}
     */
    public static long charge(long primitives) {
        return primitives > MAX_REGION_PRIMITIVES ? MAX_PRIMITIVES + 1 : primitives;
    }

    /** @return whether the current generation is already past the budget, so its meshes need not be drawn */
    public boolean pastBudget() {
        return totalPrimitives() > MAX_PRIMITIVES;
    }

    /**
     * One region to mesh.
     *
     * @param generation the region grid it belongs to
     * @param region its index in that grid
     * @param regionX its index along x
     * @param regionY along y
     * @param regionZ along z
     * @param cellSize the mesh cell's edge, in blocks
     * @param version the region's version when this job was issued
     * @param voxels the blocks to mesh, frozen
     */
    public record Job(long generation, int region, int regionX, int regionY, int regionZ, int cellSize, int version,
            HullVoxels voxels) {

        public Job {
            Objects.requireNonNull(voxels, "voxels");
        }
    }

    private HullVoxels voxels;
    private int cellSize = 1;
    private long generation;
    private int[] regions = {0, 0, 0};
    private int[] versions = new int[0];
    private long[] primitives = new long[0];
    private final BitSet pending = new BitSet();
    private long readyGeneration = -1;
    private boolean overBudget;
    private long issued;

    /**
     * Takes a finished scan.
     *
     * @param scan what the scan found
     * @return the regions to mesh now; empty when nothing changed
     */
    public List<Job> accept(HullScan.Result scan) {
        Objects.requireNonNull(scan, "scan");
        HullVoxels next = scan.voxels();
        if (!next.frozen()) {
            throw new IllegalArgumentException("a job's store must be frozen");
        }
        if (voxels == null || !voxels.extent().equals(next.extent())) {
            voxels = next;
            cellSize = 1;
            return regrid();
        }
        if (!scan.changed()) {
            return List.of();
        }
        voxels = next;
        List<Job> jobs = new ArrayList<>();
        BitSet marked = new BitSet();
        int region = HullMesher.regionCells(cellSize);
        BitSet dirty = scan.dirtySections();
        for (int section = dirty.nextSetBit(0); section >= 0; section = dirty.nextSetBit(section + 1)) {
            // The section's blocks, grown by one block: a changed cell changes its neighbours' faces and
            // the edges round it, and those may belong to the next region.
            int x0 = voxels.worldSectionX(section) * HullVoxels.SECTION - voxels.extent().min().x() - 1;
            int y0 = voxels.worldSectionY(section) * HullVoxels.SECTION - voxels.extent().min().y() - 1;
            int z0 = voxels.worldSectionZ(section) * HullVoxels.SECTION - voxels.extent().min().z() - 1;
            int x1 = x0 + HullVoxels.SECTION + 1;
            int y1 = y0 + HullVoxels.SECTION + 1;
            int z1 = z0 + HullVoxels.SECTION + 1;
            for (int rx = regionOf(x0, region, 0); rx <= regionOf(x1, region, 0); rx++) {
                for (int ry = regionOf(y0, region, 1); ry <= regionOf(y1, region, 1); ry++) {
                    for (int rz = regionOf(z0, region, 2); rz <= regionOf(z1, region, 2); rz++) {
                        int index = (rx * regions[1] + ry) * regions[2] + rz;
                        if (!marked.get(index)) {
                            marked.set(index);
                            jobs.add(issue(index, rx, ry, rz));
                        }
                    }
                }
            }
        }
        return jobs;
    }

    /**
     * A job's mesh has been built.
     *
     * @param job the job
     * @param primitiveCount how many quads and edge segments it holds
     * @return whether it is still wanted: false for a stale job, whose mesh the caller drops
     */
    public boolean complete(Job job, long primitiveCount) {
        Objects.requireNonNull(job, "job");
        if (job.generation() != generation || job.version() != versions[job.region()]) {
            return false;
        }
        primitives[job.region()] = primitiveCount;
        pending.clear(job.region());
        return true;
    }

    /**
     * What to do once a generation has come back whole: nothing when it is inside the budget, which
     * makes it {@link #ready}; the whole hull again from coarser cells when it is not.
     *
     * @return the jobs to start; empty when nothing more is to be done
     */
    public List<Job> settle() {
        if (!pending.isEmpty()) {
            return List.of();
        }
        boolean over = totalPrimitives() > MAX_PRIMITIVES;
        if (over && cellSize < HullMesher.MAX_CELL_SIZE) {
            cellSize *= 2;
            return regrid();
        }
        overBudget = over;
        readyGeneration = generation;
        return List.of();
    }

    /** @return whether every region of the current generation has come back and been settled */
    public boolean ready() {
        return readyGeneration == generation && pending.isEmpty();
    }

    /** @return the last generation that came back whole and was settled, or -1 before the first */
    public long readyGeneration() {
        return readyGeneration;
    }

    /**
     * @return whether the settled generation is past the budget even at the coarsest cells: a hull too
     *     intricate to draw, whose overlays are drawn without it
     */
    public boolean overBudget() {
        return overBudget;
    }

    /** @return the current region grid: a job from any other is stale */
    public long generation() {
        return generation;
    }

    /** @return the edge of the cells the current generation is meshed from, in blocks */
    public int cellSize() {
        return cellSize;
    }

    /** @return the blocks the current generation is meshed from, or null before the first scan */
    public HullVoxels voxels() {
        return voxels;
    }

    /** @return how many regions are waiting for their mesh */
    public int pendingRegions() {
        return pending.cardinality();
    }

    /** @return how many regions the grid holds */
    public int regionCount() {
        return versions.length;
    }

    /** @return how many jobs have been issued in all, for tests that count rebuilds */
    public long issuedJobs() {
        return issued;
    }

    /** @return the quads and edge segments of the current generation's accepted meshes */
    public long totalPrimitives() {
        long total = 0;
        for (long count : primitives) {
            total += count;
        }
        return total;
    }

    private List<Job> regrid() {
        generation++;
        regions = HullMesher.regionsOf(voxels, cellSize);
        int count = regions[0] * regions[1] * regions[2];
        versions = new int[count];
        primitives = new long[count];
        pending.clear();
        List<Job> jobs = new ArrayList<>(count);
        for (int rx = 0; rx < regions[0]; rx++) {
            for (int ry = 0; ry < regions[1]; ry++) {
                for (int rz = 0; rz < regions[2]; rz++) {
                    jobs.add(issue((rx * regions[1] + ry) * regions[2] + rz, rx, ry, rz));
                }
            }
        }
        return jobs;
    }

    private Job issue(int index, int rx, int ry, int rz) {
        versions[index]++;
        pending.set(index);
        issued++;
        return new Job(generation, index, rx, ry, rz, cellSize, versions[index], voxels);
    }

    /** The region holding a grid coordinate, in blocks, clamped to the grid. */
    private int regionOf(int block, int regionCells, int axis) {
        int cell = Math.floorDiv(block, cellSize);
        return Math.max(0, Math.min(regions[axis] - 1, Math.floorDiv(cell, regionCells)));
    }
}
