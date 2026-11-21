package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.schematic.PowerFlowNetwork;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.hologram.HologramModel;
import dev.voidcraft.client.schematic.hologram.HologramVertices;
import dev.voidcraft.client.schematic.hologram.HullDecks;
import dev.voidcraft.client.schematic.hologram.HullMesher;
import dev.voidcraft.client.schematic.hologram.HullScan;
import dev.voidcraft.client.schematic.hologram.HullVoxels;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.ByteBuffer;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One ship's hologram, from the client's blocks to vertex buffers on the GPU (ADR-0084).
 *
 * <p><b>On the render thread, bounded.</b> The client's blocks may only be read here, so this is the one
 * job the render thread does for the hull: a {@link HullScan} a bounded number of sections a frame —
 * {@link #SCAN_CELLS} cells and {@link #SCAN_NANOS} of time, twice that for a hull not yet shown — and
 * then, a bounded {@link #UPLOAD_BYTES} a frame, handing the GPU vertices the worker already wrote.
 * Nothing else about the hull is done per frame: it is drawn from the buffers with one matrix.
 *
 * <p><b>Off it, from frozen snapshots.</b> A finished scan's store is frozen and handed to
 * {@link HologramModel}, which names only the regions the changed sections touch; those are greedy-meshed
 * and written as vertex bytes on {@link #WORKERS} daemon threads, into native memory this class frees
 * whether the bytes are uploaded, found stale, or orphaned by the hologram closing. The power walk and the
 * deck survey run there too. A result from an older region version or generation is dropped, and the last
 * complete generation keeps being drawn until a new one — a new extent, a coarser cell — is whole.
 *
 * <p>One ship is kept at a time ({@link #of}), so reopening the Captain's console shows her at once; a
 * different ship, a disconnect or a lost level releases her GPU memory.
 */
final class ShipHologram implements AutoCloseable {

    /** The most cells a frame's scan reads. */
    static final int SCAN_CELLS = 262_144;

    /** The most time a frame's scan takes once the hull is shown. */
    static final long SCAN_NANOS = 750_000L;

    /** The most time a frame's scan takes while nothing is shown yet. */
    static final long FIRST_SCAN_NANOS = 1_500_000L;

    /** How often the hull is read again, game ticks. */
    static final long RESCAN_TICKS = 40;

    /** The most vertex bytes handed to the GPU in one frame, beyond the first region's. */
    static final long UPLOAD_BYTES = 4L << 20;

    /** The most time uploads take in one frame, beyond the first region's. */
    static final long UPLOAD_NANOS = 1_000_000L;

    /** The meshing threads. */
    static final int WORKERS = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/client");

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(WORKERS, work -> {
        Thread thread = new Thread(work, "Voidcraft MSD hologram");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    private static final ThreadLocal<HullMesher.Scratch> SCRATCH = ThreadLocal.withInitial(HullMesher.Scratch::new);

    /** Each block state's code and facing, packed: the render thread asks it for every cell it reads. */
    private static final Map<BlockState, Integer> PACKED = new IdentityHashMap<>();

    private static ShipHologram current;

    /** How the hull shown stands against the blocks. */
    enum Status {
        /** Drawn from every block. */
        READY,
        /** Not read yet; the overlays are drawn without it. */
        SCANNING,
        /** Drawn from coarser cells to stay inside the budget. */
        COARSE,
        /** Larger than the display reads; the overlays are drawn without it. */
        TOO_LARGE
    }

    private final long shipId;
    private final HologramModel model = new HologramModel();
    private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private BlockRegion extent;
    private boolean tooLarge;
    private HullScan scan;
    private long scanStarted = Long.MIN_VALUE;
    private HullVoxels voxels;
    private List<HullScan.Aim> aims = List.of();
    private Set<BlockCell> power = Set.of();
    private boolean powerComplete = true;
    private long hullVersion;
    private HologramBuffers front;
    private HologramBuffers back;
    private volatile HullDecks decks = HullDecks.NONE;
    private final AtomicInteger deckSurvey = new AtomicInteger();
    private PowerFlowNetwork flow = PowerFlowNetwork.EMPTY;
    private ShipSystemsProjection flowProjection;
    private long flowVersion = -1;
    private boolean flowRunning;
    private volatile FlowResult flowResult;

    private record Built(HologramModel.Job job, ByteBuffer faces, int faceVertices, ByteBuffer edges, int edgeVertices,
            long primitives) {

        long bytes() {
            return (faces == null ? 0 : faces.remaining()) + (edges == null ? 0 : edges.remaining());
        }

        void free() {
            if (faces != null) {
                MemoryUtil.memFree(faces);
            }
            if (edges != null) {
                MemoryUtil.memFree(edges);
            }
        }
    }

    private record FlowResult(PowerFlowNetwork network, ShipSystemsProjection projection, long version) {
    }

    private ShipHologram(long shipId) {
        this.shipId = shipId;
    }

    /**
     * The hologram of a ship, kept from the last frame when it is the same ship.
     *
     * @param shipId the ship's Valkyrien Skies id
     * @return its hologram
     */
    static ShipHologram of(long shipId) {
        if (current == null || current.shipId != shipId) {
            release();
            current = new ShipHologram(shipId);
        }
        return current;
    }

    /**
     * A hologram of its own, not the one {@link #of} keeps: the transporter's cache keeps several (ADR-0152
     * Amendment 6) and closes each itself, so the MSD's kept ship is never disturbed by it.
     *
     * @param shipId the ship's Valkyrien Skies id
     * @return a new hologram; its caller closes it
     */
    static ShipHologram detached(long shipId) {
        return new ShipHologram(shipId);
    }

    /** @return the GPU bytes its vertex buffers hold */
    long gpuBytes() {
        return (front == null ? 0 : front.bytes()) + (back == null ? 0 : back.bytes());
    }

    /** Releases the kept hologram and its GPU memory: on a disconnect, or a ship no longer shown. */
    static void release() {
        if (current != null) {
            current.close();
            current = null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The frame's work.

    /**
     * Moves the hologram on by one frame: reads the next few sections, starts the meshing a finished
     * read calls for, and hands the GPU what the worker has built, all within their budgets.
     *
     * @param level the client level
     */
    void update(ClientLevel level) {
        if (closed.get()) {
            return;
        }
        scanStep(level);
        uploadStep();
        FlowResult result = flowResult;
        if (result != null) {
            flowResult = null;
            flowRunning = false;
            flow = result.network();
            flowProjection = result.projection();
            flowVersion = result.version();
        }
    }

    private void scanStep(ClientLevel level) {
        long now = level.getGameTime();
        if (scan == null) {
            boolean due = scanStarted == Long.MIN_VALUE || now - scanStarted >= RESCAN_TICKS || now < scanStarted;
            if (!due) {
                return;
            }
            scanStarted = now;
            Optional<BlockRegion> region = VsClientShipTransforms.blockExtent(level, shipId);
            if (region.isEmpty()) {
                extent = null;
                return;
            }
            extent = region.get();
            if (!HullVoxels.fits(extent)) {
                // Too large to read, but not to describe: the bubble, the systems and the contacts are
                // all drawn from the extent and the projection alone.
                tooLarge = true;
                forgetHull();
                return;
            }
            tooLarge = false;
            scan = new HullScan(extent, voxels);
        }
        long deadline = System.nanoTime() + (front == null ? FIRST_SCAN_NANOS : SCAN_NANOS);
        scan.step((sx, sy, sz, codes, facings) -> read(level, sx, sy, sz, codes, facings), SCAN_CELLS,
                () -> System.nanoTime() > deadline);
        if (!scan.done()) {
            return;
        }
        HullScan.Result result = scan.result();
        scan = null;
        if (result.changed() || voxels == null) {
            voxels = result.voxels();
            power = result.power();
            powerComplete = result.powerComplete();
            hullVersion++;
            surveyDecks(voxels);
        }
        if (!result.aims().equals(aims)) {
            aims = result.aims();
        }
        for (HologramModel.Job job : model.accept(result)) {
            submit(job);
        }
    }

    /** Drops everything read from the hull's blocks. */
    private void forgetHull() {
        scan = null;
        voxels = null;
        aims = List.of();
        power = Set.of();
        powerComplete = true;
        hullVersion++;
        decks = HullDecks.NONE;
        if (front != null) {
            front.close();
            front = null;
        }
        if (back != null) {
            back.close();
            back = null;
        }
    }

    private void uploadStep() {
        long started = System.nanoTime();
        long bytes = 0;
        Built next;
        while ((next = built.peek()) != null) {
            if (bytes > 0 && (bytes + next.bytes() > UPLOAD_BYTES || System.nanoTime() - started > UPLOAD_NANOS)) {
                return;
            }
            built.poll();
            try {
                bytes += next.bytes();
                accept(next);
            } finally {
                next.free();
            }
        }
    }

    private void accept(Built next) {
        HologramModel.Job job = next.job();
        if (voxels == null || !model.complete(job, next.primitives())) {
            return;
        }
        if (!model.pastBudget()) {
            // A generation already past the budget is never shown: nothing more of it goes to the GPU.
            HologramBuffers target = setFor(job);
            target.put(job.region(), next.faces(), next.faceVertices(), next.edges(), next.edgeVertices());
        }
        for (HologramModel.Job follow : model.settle()) {
            submit(follow);
        }
        if (back != null && model.readyGeneration() == back.generation()) {
            if (front != null) {
                front.close();
            }
            front = back;
            back = null;
        }
    }

    private HologramBuffers setFor(HologramModel.Job job) {
        if (front != null && front.generation() == job.generation()) {
            return front;
        }
        if (back == null || back.generation() != job.generation()) {
            if (back != null) {
                back.close();
            }
            back = new HologramBuffers(job.generation(), job.cellSize(), job.voxels().extent().min(),
                    model.regionCount());
        }
        return back;
    }

    private void submit(HologramModel.Job job) {
        try {
            EXECUTOR.execute(() -> build(job));
        } catch (RejectedExecutionException rejected) {
            LOGGER.warn("The systems display could not queue a hull region", rejected);
        }
    }

    /** On a worker: meshes one region and writes its vertices into native memory. */
    private void build(HologramModel.Job job) {
        if (closed.get()) {
            return;
        }
        ByteBuffer faces = null;
        ByteBuffer edges = null;
        Built result;
        try {
            HullMesher.RegionMesh mesh = HullMesher.mesh(job.voxels(), job.cellSize(), job.regionX(), job.regionY(),
                    job.regionZ(), SCRATCH.get());
            long primitives = (long) mesh.quads().length + mesh.edges().length;
            if (HologramModel.charge(primitives) != primitives) {
                // Past what one region may hold: the hull is meshed coarser, so these bytes are never written.
                built.add(new Built(job, null, 0, null, 0, HologramModel.charge(primitives)));
                if (closed.get()) {
                    drain();
                }
                return;
            }
            if (mesh.quads().length > 0) {
                faces = MemoryUtil.memAlloc(HologramVertices.faceBytes(mesh));
                HologramVertices.writeFaces(mesh, faces);
                faces.flip();
            }
            if (mesh.edges().length > 0) {
                edges = MemoryUtil.memAlloc(HologramVertices.edgeBytes(mesh));
                HologramVertices.writeEdges(mesh, edges);
                edges.flip();
            }
            result = new Built(job, faces, mesh.quads().length * 4, edges, mesh.edges().length * 4,
                    (long) mesh.quads().length + mesh.edges().length);
        } catch (RuntimeException | OutOfMemoryError failure) {
            if (faces != null) {
                MemoryUtil.memFree(faces);
            }
            if (edges != null) {
                MemoryUtil.memFree(edges);
            }
            LOGGER.error("The systems display could not mesh a hull region; it is drawn empty", failure);
            // The region still comes back, empty, so the generation it belongs to can finish.
            result = new Built(job, null, 0, null, 0, 0);
        }
        built.add(result);
        if (closed.get()) {
            drain();
        }
    }

    private void drain() {
        Built orphan;
        while ((orphan = built.poll()) != null) {
            orphan.free();
        }
    }

    private void surveyDecks(HullVoxels store) {
        int survey = deckSurvey.incrementAndGet();
        try {
            EXECUTOR.execute(() -> {
                HullDecks found = HullDecks.of(store.layerCounts());
                if (deckSurvey.get() == survey && !closed.get()) {
                    decks = found;
                }
            });
        } catch (RejectedExecutionException rejected) {
            LOGGER.warn("The systems display could not survey the hull's decks", rejected);
        }
    }

    /**
     * The power walk for a projection, computed on a worker whenever the projection or the hull's
     * blocks change; the last one is drawn until the new one is ready.
     *
     * @param projection the Captain's systems projection
     * @return the walk to draw
     */
    PowerFlowNetwork flowOf(ShipSystemsProjection projection) {
        if (voxels == null) {
            // Without the hull's blocks the conduits are unknown, and a walk over the projection's listed
            // parts alone would draw every run it cannot see as unpowered.
            return PowerFlowNetwork.EMPTY;
        }
        if (!flowRunning && (projection != flowProjection || hullVersion != flowVersion)) {
            flowRunning = true;
            Set<BlockCell> cells = power;
            boolean complete = powerComplete;
            long version = hullVersion;
            try {
                EXECUTOR.execute(() -> {
                    PowerFlowNetwork network;
                    try {
                        network = PowerFlowNetwork.ofShip(projection, cells, complete);
                    } catch (RuntimeException failure) {
                        LOGGER.error("The systems display could not walk the power network", failure);
                        network = PowerFlowNetwork.EMPTY;
                    }
                    flowResult = new FlowResult(network, projection, version);
                });
            } catch (RejectedExecutionException rejected) {
                flowRunning = false;
            }
        }
        return flow;
    }

    // ---------------------------------------------------------------------------------------------
    // Reading the client's blocks.

    /** Reads one world section into codes and facings: the scan's reader. */
    private static boolean read(ClientLevel level, int sx, int sy, int sz, byte[] codes, byte[] facings) {
        LevelChunk chunk = level.getChunk(sx, sz);
        if (chunk == null || chunk instanceof EmptyLevelChunk) {
            return false;
        }
        int index = chunk.getSectionIndexFromSectionY(sy);
        if (index < 0 || index >= chunk.getSectionsCount()) {
            return false;
        }
        LevelChunkSection section = chunk.getSection(index);
        if (section == null || section.hasOnlyAir()) {
            return false;
        }
        BlockState last = null;
        int packed = 0;
        int i = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState state = section.getBlockState(x, y, z);
                    if (state != last) {
                        last = state;
                        packed = packedOf(state);
                    }
                    codes[i] = (byte) (packed & 15);
                    facings[i] = (byte) (packed >> 4);
                    i++;
                }
            }
        }
        return true;
    }

    /** A block state's code (low four bits) and, for a mount or an array, its facing (the next four). */
    private static int packedOf(BlockState state) {
        Integer known = PACKED.get(state);
        if (known != null) {
            return known;
        }
        int packed = 0;
        if (!state.isAir()) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            SchematicPalette.Family family = SchematicPalette.familyOf(id.getNamespace(), id.getPath());
            packed = family.ordinal() + 1;
            if ((family == SchematicPalette.Family.WEAPONS || family == SchematicPalette.Family.SENSORS)
                    && state.hasProperty(BlockStateProperties.FACING)) {
                packed |= (facingOf(state.getValue(BlockStateProperties.FACING)).ordinal() + 1) << 4;
            }
        }
        PACKED.put(state, packed);
        return packed;
    }

    private static BlockFacing facingOf(Direction direction) {
        return switch (direction) {
            case DOWN -> BlockFacing.DOWN;
            case UP -> BlockFacing.UP;
            case NORTH -> BlockFacing.NORTH;
            case SOUTH -> BlockFacing.SOUTH;
            case WEST -> BlockFacing.WEST;
            case EAST -> BlockFacing.EAST;
        };
    }

    // ---------------------------------------------------------------------------------------------
    // What the view reads.

    /** @return the ship's block extent as last read, or null when the client holds no extent for her */
    BlockRegion extent() {
        return extent;
    }

    /** @return the mesh to draw: the last complete generation, if there is one */
    Optional<HologramBuffers> mesh() {
        return tooLarge || model.overBudget() ? Optional.empty() : Optional.ofNullable(front);
    }

    /** @return every mount and array with a facing */
    List<HullScan.Aim> aims() {
        return aims;
    }

    /** @return the hull's cells as last read whole, or null before the first read has finished */
    HullVoxels voxels() {
        return voxels;
    }

    /** @return a count that moves whenever a read found the hull changed */
    long hullVersion() {
        return hullVersion;
    }

    /** @return the hull's decks, lowest first; none until surveyed */
    HullDecks decks() {
        return decks;
    }

    /** @return how the hull shown stands against the blocks */
    Status status() {
        if (tooLarge || front != null && model.overBudget()) {
            return Status.TOO_LARGE;
        }
        if (front == null) {
            return Status.SCANNING;
        }
        return front.cellSize() > 1 ? Status.COARSE : Status.READY;
    }

    /** @return the edge of the cells the hull is drawn from, 1 when every block has its own faces */
    int cellSize() {
        return front == null ? 1 : front.cellSize();
    }

    /** @return how much of the current read is done, 0 to 1; 1 when none is under way */
    double scanProgress() {
        return scan == null ? 1.0 : scan.progress();
    }

    @Override
    public void close() {
        if (closed.getAndSet(true)) {
            return;
        }
        drain();
        if (front != null) {
            front.close();
            front = null;
        }
        if (back != null) {
            back.close();
            back = null;
        }
        scan = null;
        voxels = null;
    }
}
