package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.transporter.AppearanceGrid;
import dev.voidcraft.client.transporter.GreedyFaces;
import dev.voidcraft.client.transporter.HologramCachePolicy;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A ship as she looks, for the transporter's Physical mode (ADR-0152 Amendment 7, plan section 6.4): every exposed face
 * of her blocks drawn with its block's own texture from the block atlas, lit by a fixed key light, light-emitting
 * blocks at full brightness and see-through ones after the rest, half transparent.
 *
 * <p>Two paths (Amendment 20). While {@link PhysicalPrimaryMesh#available()}, the primary technique: faces merged by
 * {@link GreedyFaces} with ambient occlusion baked at LOD 0, model blocks from their baked quads, the block textures
 * tiled by the {@code transporter_hologram_physical} shader, a see-through pass and, in the focused view, a glow pass.
 * Otherwise (a shader pack, or the shader failed) the vanilla-shader fallback: one quad per exposed cell face, no
 * merging, rim or scanline. Fast graphics floors the level of detail at 1, draws see-through blocks solid and adds no
 * glow (plan section 6.10). Either way the level of detail rises where a hull has more faces than {@link #MAX_FACES}.
 * It draws only ships whose blocks the client holds and the viewer is entitled to: their own and allied ships, which
 * are the only ships a console can hold before boarding, and contacts' appearance shells.
 *
 * <p><b>Bounded.</b> The client's blocks are read on the render thread, {@link #SECTIONS_PER_FRAME} sections a frame;
 * the faces are found on a worker from a frozen copy; the vertices are written on the render thread at most
 * {@link #FACES_PER_FRAME} a frame and uploaded once. A ship is read again every {@link #RESCAN_NANOS} while drawn.
 */
final class PhysicalHologram implements AutoCloseable {

    /** The most time a frame's block reads take. */
    static final long SCAN_NANOS = 750_000L;
    /** A builder's owner that has not written for this long gives it up to another. */
    static final long ABANDONED_NANOS = 200_000_000L;
    /** The fewest nanoseconds between two updates of one hologram: the screen and the projection share a frame. */
    static final long UPDATE_GAP_NANOS = 3_000_000L;

    /** The most faces a hull is drawn with at its level of detail. */
    static final int MAX_FACES = 120_000;
    /** Sections of blocks read in one frame. */
    static final int SECTIONS_PER_FRAME = 24;
    /** Faces written as vertices in one frame. */
    static final int FACES_PER_FRAME = 12_000;
    /** How often a drawn hull is read again. */
    static final long RESCAN_NANOS = 5_000_000_000L;
    /** The most GPU memory Physical meshes may hold between them. */
    static final long MAX_BYTES = 64L << 20;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/transporter");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "Voidcraft transporter hologram");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final float[] SHADE = {1.0f, 0.5f, 0.8f, 0.8f, 0.62f, 0.62f};
    private static final Direction[] DIRECTIONS = {Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH,
        Direction.WEST, Direction.EAST};
    private static final HologramCachePolicy<Long> POLICY = new HologramCachePolicy<>(4, MAX_BYTES);
    private static final Map<Long, PhysicalHologram> KEPT = new HashMap<>();
    /**
     * One builder for every Physical mesh, one mesh at a time: 1.20.1's builder has no way to free its native memory,
     * so it is kept and reused rather than made per mesh. It grows as a mesh needs and frees what it outgrows.
     */
    private static final BufferBuilder BUILDER = new BufferBuilder(1 << 20);
    private static PhysicalHologram builderOwner;
    private static int reloadSeen;
    private static long builderWritten;

    private final long shipId;
    /** A contact's appearance shell this hologram is drawn from instead of client blocks (ADR-0154 D3). */
    private final dev.voidcraft.model.transporter.HullAppearanceShell shell;
    private BlockRegion extent;
    private AppearanceGrid grid;
    private int nextSection;
    private int sectionsX;
    private int sectionsY;
    private int sectionsZ;
    private long scannedAt = Long.MIN_VALUE;
    private CompletableFuture<Faces> meshing;
    private Faces pending;
    private int written;
    private VertexBuffer buffer;
    private VertexBuffer glassBuffer;
    private VertexBuffer glowBuffer;
    private boolean meshPrimary;
    private boolean meshFast;
    private BlockRegion bufferExtent;
    /** The primary technique's progress: the pass being written, 0 opaque, 1 see-through, 2 glow. */
    private int pass;
    private final VertexBuffer[] building = new VertexBuffer[3];
    private final List<GreedyFaces.Merged> glowing = new ArrayList<>();
    private final Set<Long> modelCells = new HashSet<>();
    private int modelQuads;
    private long buildingBytes;
    private long bytes;
    private int lod = -1;
    private boolean tooLarge;
    private boolean closed;
    private long lastUpdate = Long.MIN_VALUE;

    /**
     * A finished mesh's faces: the per-cell quads for the fallback, or the merged ones in their two passes.
     *
     * @param quads the fallback's quads, empty on the primary path
     * @param opaque the primary path's opaque pass
     * @param glass its see-through pass, empty under Fast graphics
     * @param lod the level of detail
     * @param extent the extent it was read from
     * @param primary whether it is for the primary path
     * @param fast whether it was made under Fast graphics
     */
    private record Faces(List<AppearanceGrid.Quad> quads, List<GreedyFaces.Merged> opaque,
            List<GreedyFaces.Merged> glass, int lod, BlockRegion extent, boolean primary, boolean fast) {
    }

    private PhysicalHologram(long shipId) {
        this.shipId = shipId;
        this.shell = null;
    }

    private PhysicalHologram(dev.voidcraft.model.transporter.HullAppearanceShell shell) {
        this.shipId = Long.MIN_VALUE;
        this.shell = shell;
    }

    private static final Map<Long, PhysicalHologram> SHELLS = new HashMap<>();

    /**
     * A contact's appearance shell as a Physical hologram (ADR-0154 D3): the same faces, textures and light as an own
     * ship's, from the shell's cells, one cell drawn as one block. Kept per contact until its revision or tier changes.
     *
     * @param shell the shell the server sent
     * @return its hologram
     */
    static PhysicalHologram ofShell(dev.voidcraft.model.transporter.HullAppearanceShell shell) {
        dropAfterReload();
        PhysicalHologram kept = SHELLS.get(shell.target());
        if (kept != null && (kept.shell.revision() != shell.revision() || kept.shell.deep() != shell.deep())) {
            kept.close();
            kept = null;
        }
        if (kept == null) {
            if (SHELLS.size() >= 4) {
                SHELLS.values().forEach(PhysicalHologram::close);
                SHELLS.clear();
            }
            kept = new PhysicalHologram(shell);
            SHELLS.put(shell.target(), kept);
        }
        return kept;
    }

    /**
     * @return the shell's cells as the extent the mesh is drawn from: its lowest corner at the origin, so a model point
     *     maps to a cell by {@code (point - origin) / cellSize}
     */
    BlockRegion shellExtent() {
        return shell == null ? null : BlockRegion.between(new dev.voidcraft.model.space.BlockCell(0, 0, 0),
                new dev.voidcraft.model.space.BlockCell(shell.sizeX() - 1, shell.sizeY() - 1, shell.sizeZ() - 1));
    }

    /**
     * @param ship a ship, by its Valkyrien Skies id
     * @return her Physical hologram, kept from earlier frames when drawn recently
     */
    static PhysicalHologram of(long ship) {
        dropAfterReload();
        PhysicalHologram hologram = KEPT.computeIfAbsent(ship, PhysicalHologram::new);
        for (Long gone : POLICY.touch(ship, hologram.bytes, Set.of())) {
            PhysicalHologram released = KEPT.remove(gone);
            if (released != null) {
                released.close();
            }
        }
        return hologram;
    }

    /** A resource reload may have changed every model and the atlas: the meshes are dropped and built again lazily. */
    private static void dropAfterReload() {
        int generation = PhysicalShaders.generation();
        if (generation != reloadSeen) {
            reloadSeen = generation;
            release();
        }
    }

    /** Releases every Physical mesh: a disconnect, a level change or a resource reload. */
    static void release() {
        for (PhysicalHologram hologram : KEPT.values()) {
            hologram.close();
        }
        KEPT.clear();
        POLICY.clear();
        SHELLS.values().forEach(PhysicalHologram::close);
        SHELLS.clear();
        PhysicalPrimaryMesh.forgetKinds();
    }

    /**
     * Moves the hologram on by a frame: reads more blocks, takes a finished mesh, writes more vertices.
     *
     * @param level the client level
     */
    void update(ClientLevel level) {
        if (closed) {
            return;
        }
        long now = System.nanoTime();
        if (lastUpdate != Long.MIN_VALUE && now - lastUpdate < UPDATE_GAP_NANOS) {
            // Drawn twice this frame (the focused view and the projection over the console): one update is enough.
            return;
        }
        lastUpdate = now;
        boolean primary = PhysicalPrimaryMesh.available();
        boolean fast = fast();
        if (buffer != null && grid == null && meshing == null && pending == null
                && (meshPrimary != primary || meshFast != fast)) {
            // A shader pack switched on or off, the shader failed, or the graphics setting changed: built again.
            scannedAt = Long.MIN_VALUE;
        }
        if (shell != null) {
            if (grid == null && meshing == null && pending == null && scannedAt == Long.MIN_VALUE) {
                beginShell();
            }
        } else if (grid == null && meshing == null && pending == null
                && (scannedAt == Long.MIN_VALUE || now - scannedAt > RESCAN_NANOS)) {
            begin(level);
        }
        if (grid != null) {
            scan(level);
        }
        if (meshing != null && meshing.isDone()) {
            try {
                pending = meshing.join();
            } catch (RuntimeException failure) {
                LOGGER.warn("the Physical hologram of ship {} could not be meshed: {}", shipId, failure.toString());
                pending = null;
            }
            meshing = null;
            written = 0;
        }
        if (pending != null) {
            if (pending.primary() && !PhysicalPrimaryMesh.available()) {
                // The shader went away while the faces were found: found again for the fallback.
                pending = null;
                scannedAt = Long.MIN_VALUE;
            } else if (pending.primary()) {
                writePrimary();
            } else {
                write();
            }
        }
    }

    private static boolean fast() {
        return Minecraft.getInstance().options.graphicsMode().get() == GraphicsStatus.FAST;
    }

    /**
     * Fills the grid from the shell: each material drawn as a block, the block itself when a DEEP shell names one and
     * this client knows it, else its class's stand-in (plan section 6.6); glass marked see-through.
     */
    private void beginShell() {
        extent = shellExtent();
        grid = new AppearanceGrid(shell.sizeX(), shell.sizeY(), shell.sizeZ());
        int[] keys = new int[shell.palette().size() + 1];
        for (int i = 0; i < shell.palette().size(); i++) {
            BlockState state = standIn(shell.palette().get(i));
            keys[i + 1] = Block.BLOCK_STATE_REGISTRY.getId(state) + 1;
            PhysicalPrimaryMesh.classify(grid, keys[i + 1], state);
        }
        byte[] cells = shell.cells();
        for (int x = 0; x < shell.sizeX(); x++) {
            for (int y = 0; y < shell.sizeY(); y++) {
                for (int z = 0; z < shell.sizeZ(); z++) {
                    int value = cells[(x * shell.sizeY() + y) * shell.sizeZ() + z] & 0xFF;
                    if (value != 0) {
                        grid.set(x, y, z, keys[value]);
                    }
                }
            }
        }
        sectionsX = 0;
        sectionsY = 0;
        sectionsZ = 0;
        nextSection = 0;
    }

    /** The block a shell material is drawn as. */
    static BlockState standIn(dev.voidcraft.model.transporter.HullAppearanceShell.Material material) {
        if (material.block().isPresent()) {
            net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(
                    material.block().get());
            if (id != null && net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(id)) {
                BlockState state = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(id).defaultBlockState();
                if (!state.isAir()) {
                    return state;
                }
            }
        }
        return switch (material.material()) {
            case HULL -> net.minecraft.world.level.block.Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState();
            case ARMOUR -> net.minecraft.world.level.block.Blocks.GRAY_CONCRETE.defaultBlockState();
            case GLASS -> net.minecraft.world.level.block.Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState();
            case LIGHT -> net.minecraft.world.level.block.Blocks.SEA_LANTERN.defaultBlockState();
            case ENGINE -> net.minecraft.world.level.block.Blocks.ORANGE_CONCRETE.defaultBlockState();
            case WEAPON -> net.minecraft.world.level.block.Blocks.RED_CONCRETE.defaultBlockState();
            case SENSOR -> net.minecraft.world.level.block.Blocks.WHITE_CONCRETE.defaultBlockState();
            case OTHER -> net.minecraft.world.level.block.Blocks.CYAN_TERRACOTTA.defaultBlockState();
        };
    }

    private void begin(ClientLevel level) {
        Optional<BlockRegion> box = VsClientShipTransforms.blockExtent(level, shipId);
        if (box.isEmpty()) {
            return;
        }
        BlockRegion region = box.get();
        long cells = (long) (region.max().x() - region.min().x() + 1) * (region.max().y() - region.min().y() + 1)
                * (region.max().z() - region.min().z() + 1);
        if (cells > AppearanceGrid.MAX_CELLS) {
            tooLarge = true;
            scannedAt = System.nanoTime();
            return;
        }
        extent = region;
        grid = new AppearanceGrid(region.max().x() - region.min().x() + 1, region.max().y() - region.min().y() + 1,
                region.max().z() - region.min().z() + 1);
        sectionsX = Math.floorDiv(region.max().x(), 16) - Math.floorDiv(region.min().x(), 16) + 1;
        sectionsY = Math.floorDiv(region.max().y(), 16) - Math.floorDiv(region.min().y(), 16) + 1;
        sectionsZ = Math.floorDiv(region.max().z(), 16) - Math.floorDiv(region.min().z(), 16) + 1;
        nextSection = 0;
    }

    private void scan(ClientLevel level) {
        int total = sectionsX * sectionsY * sectionsZ;
        int baseX = Math.floorDiv(extent.min().x(), 16);
        int baseY = Math.floorDiv(extent.min().y(), 16);
        int baseZ = Math.floorDiv(extent.min().z(), 16);
        long started = System.nanoTime();
        for (int read = 0; read < SECTIONS_PER_FRAME && nextSection < total
                && System.nanoTime() - started < SCAN_NANOS; read++, nextSection++) {
            int sx = baseX + nextSection / (sectionsY * sectionsZ);
            int sy = baseY + nextSection / sectionsZ % sectionsY;
            int sz = baseZ + nextSection % sectionsZ;
            readSection(level, sx, sy, sz);
        }
        if (nextSection >= total) {
            AppearanceGrid frozen = grid.copy();
            BlockRegion region = extent;
            grid = null;
            scannedAt = System.nanoTime();
            boolean primary = PhysicalPrimaryMesh.available();
            boolean fast = fast();
            meshing = CompletableFuture.supplyAsync(() -> mesh(frozen, region, primary, fast), WORKER);
        }
    }

    /** The worker's half: the faces at the finest level of detail within the cap, merged on the primary path. */
    private static Faces mesh(AppearanceGrid frozen, BlockRegion region, boolean primary, boolean fast) {
        int finest = frozen.finestWithin(MAX_FACES);
        if (finest < 0) {
            return new Faces(List.of(), List.of(), List.of(), -1, region, primary, fast);
        }
        int chosen = fast ? Math.max(1, finest) : finest;
        if (chosen > AppearanceGrid.MAX_LOD) {
            chosen = finest;
        }
        List<AppearanceGrid.Quad> quads = frozen.faces(chosen, MAX_FACES);
        if (!primary) {
            return new Faces(quads, List.of(), List.of(), chosen, region, false, fast);
        }
        List<GreedyFaces.Merged> opaque = new ArrayList<>();
        List<GreedyFaces.Merged> glass = new ArrayList<>();
        for (GreedyFaces.Merged merged : GreedyFaces.merge(frozen, quads, chosen)) {
            (frozen.isSeeThrough(merged.key()) && !fast ? glass : opaque).add(merged);
        }
        return new Faces(List.of(), opaque, glass, chosen, region, true, fast);
    }

    private void readSection(ClientLevel level, int sx, int sy, int sz) {
        LevelChunk chunk = level.getChunk(sx, sz);
        if (chunk == null || chunk instanceof EmptyLevelChunk) {
            return;
        }
        int index = chunk.getSectionIndexFromSectionY(sy);
        if (index < 0 || index >= chunk.getSectionsCount()) {
            return;
        }
        LevelChunkSection section = chunk.getSection(index);
        if (section == null || section.hasOnlyAir()) {
            return;
        }
        for (int y = 0; y < 16; y++) {
            int gy = sy * 16 + y - extent.min().y();
            if (gy < 0 || gy >= grid.sizeY()) {
                continue;
            }
            for (int z = 0; z < 16; z++) {
                int gz = sz * 16 + z - extent.min().z();
                if (gz < 0 || gz >= grid.sizeZ()) {
                    continue;
                }
                for (int x = 0; x < 16; x++) {
                    int gx = sx * 16 + x - extent.min().x();
                    if (gx < 0 || gx >= grid.sizeX()) {
                        continue;
                    }
                    BlockState state = section.getBlockState(x, y, z);
                    if (state.isAir()) {
                        continue;
                    }
                    int key = Block.BLOCK_STATE_REGISTRY.getId(state) + 1;
                    grid.set(gx, gy, gz, key);
                    PhysicalPrimaryMesh.classify(grid, key, state);
                }
            }
        }
    }

    private void write() {
        if (builderOwner != this) {
            if (builderOwner != null && System.nanoTime() - builderWritten < ABANDONED_NANOS) {
                return;
            }
            if (builderOwner != null) {
                // Its owner stopped being drawn half way through: it starts over when it is drawn again.
                builderOwner.restart();
                abandonBatch();
            }
            builderOwner = this;
            BUILDER.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
        }
        builderWritten = System.nanoTime();
        Minecraft client = Minecraft.getInstance();
        RandomSource random = RandomSource.create(42L);
        List<AppearanceGrid.Quad> quads = pending.quads();
        int end = Math.min(quads.size(), written + FACES_PER_FRAME);
        for (int i = written; i < end; i++) {
            AppearanceGrid.Quad quad = quads.get(i);
            BlockState state = Block.BLOCK_STATE_REGISTRY.byId(quad.key() - 1);
            if (state == null) {
                continue;
            }
            face(BUILDER, client, random, state, quad);
        }
        written = end;
        if (written < quads.size()) {
            return;
        }
        BufferBuilder.RenderedBuffer rendered = BUILDER.endOrDiscardIfEmpty();
        builderOwner = null;
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        bytes = 0;
        if (rendered != null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(rendered);
            VertexBuffer.unbind();
            bytes = (long) quads.size() * 4 * DefaultVertexFormat.POSITION_COLOR_TEX.getVertexSize();
        }
        closeSideBuffers();
        meshPrimary = false;
        meshFast = pending.fast();
        lod = pending.lod();
        tooLarge = lod < 0;
        bufferExtent = pending.extent();
        pending = null;
    }

    /** Forgets a half-written mesh, so it is written again from the start. */
    private void restart() {
        written = 0;
        pass = 0;
        glowing.clear();
        modelCells.clear();
        modelQuads = 0;
        buildingBytes = 0;
        for (int i = 0; i < building.length; i++) {
            if (building[i] != null) {
                building[i].close();
                building[i] = null;
            }
        }
    }

    /**
     * The primary path's writer: the opaque pass, then the see-through one, then the glow, each ended and uploaded in
     * turn, {@link #FACES_PER_FRAME} faces or model quads a frame. The mesh drawn until now is kept until all three are
     * done.
     */
    private void writePrimary() {
        if (builderOwner != this) {
            if (builderOwner != null && System.nanoTime() - builderWritten < ABANDONED_NANOS) {
                return;
            }
            if (builderOwner != null) {
                builderOwner.restart();
                abandonBatch();
            }
            restart();
            builderOwner = this;
            BUILDER.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
        }
        builderWritten = System.nanoTime();
        Minecraft client = Minecraft.getInstance();
        RandomSource random = RandomSource.create(42L);
        int cell = 1 << pending.lod();
        int budget = FACES_PER_FRAME;
        while (pass < 3 && budget > 0) {
            List<GreedyFaces.Merged> faces = pass == 0 ? pending.opaque() : pass == 1 ? pending.glass() : glowing;
            int end = Math.min(faces.size(), written + budget);
            for (int i = written; i < end; i++) {
                GreedyFaces.Merged merged = faces.get(i);
                BlockState state = Block.BLOCK_STATE_REGISTRY.byId(merged.key() - 1);
                if (state == null) {
                    continue;
                }
                budget -= writeOne(client, random, state, merged, cell);
            }
            written = end;
            if (written < faces.size()) {
                return;
            }
            BufferBuilder.RenderedBuffer rendered = BUILDER.endOrDiscardIfEmpty();
            if (rendered != null) {
                VertexBuffer uploaded = new VertexBuffer(VertexBuffer.Usage.STATIC);
                uploaded.bind();
                buildingBytes += (long) rendered.drawState().vertexCount()
                        * DefaultVertexFormat.NEW_ENTITY.getVertexSize();
                uploaded.upload(rendered);
                VertexBuffer.unbind();
                building[pass] = uploaded;
            }
            pass++;
            written = 0;
            if (pass == 2 && pending.fast()) {
                // Fast graphics adds no glow.
                pass = 3;
            }
            if (pass < 3) {
                BUILDER.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            }
        }
        if (pass < 3) {
            return;
        }
        builderOwner = null;
        if (buffer != null) {
            buffer.close();
        }
        closeSideBuffers();
        buffer = building[0];
        glassBuffer = building[1];
        glowBuffer = building[2];
        building[0] = null;
        building[1] = null;
        building[2] = null;
        bytes = buildingBytes;
        meshPrimary = true;
        meshFast = pending.fast();
        lod = pending.lod();
        tooLarge = lod < 0;
        bufferExtent = pending.extent();
        pending = null;
        pass = 0;
        glowing.clear();
        modelCells.clear();
        modelQuads = 0;
        buildingBytes = 0;
    }

    /**
     * Writes one merged face, or at LOD 0 the model block it belongs to, once a cell and within the model-quad cap.
     *
     * @return what it cost of the frame's budget
     */
    private int writeOne(Minecraft client, RandomSource random, BlockState state, GreedyFaces.Merged merged,
            int cell) {
        if (pass < 2 && state.getLightEmission() > 0) {
            glowing.add(merged);
        }
        if (pass < 2 && pending.lod() == 0 && PhysicalPrimaryMesh.isModelKey(merged.key())) {
            long at = ((long) merged.x() << 42) ^ ((long) merged.y() << 21) ^ merged.z();
            if (modelCells.contains(at)) {
                return 0;
            }
            int count = PhysicalPrimaryMesh.modelQuads(client, random, state);
            if (count > 0 && modelQuads + count <= PhysicalPrimaryMesh.MAX_MODEL_QUADS) {
                modelCells.add(at);
                modelQuads += count;
                PhysicalPrimaryMesh.writeModel(BUILDER, client, random, state, merged.x(), merged.y(), merged.z());
                return Math.max(1, count);
            }
            // Past the cap, a model block is drawn as its box with its face's sprite.
        }
        PhysicalPrimaryMesh.writeMerged(BUILDER, merged, cell, PhysicalPrimaryMesh.look(client, random, state,
                merged.face()), pending.fast());
        return 1;
    }

    private void closeSideBuffers() {
        if (glassBuffer != null) {
            glassBuffer.close();
            glassBuffer = null;
        }
        if (glowBuffer != null) {
            glowBuffer.close();
            glowBuffer = null;
        }
    }

    private static void face(BufferBuilder out, Minecraft client, RandomSource random, BlockState state,
            AppearanceGrid.Quad quad) {
        Direction direction = DIRECTIONS[quad.face().ordinal()];
        BakedModel model = client.getBlockRenderer().getBlockModel(state);
        TextureAtlasSprite sprite;
        List<BakedQuad> baked = model.getQuads(state, direction, random);
        if (baked.isEmpty()) {
            baked = model.getQuads(state, null, random);
        }
        sprite = baked.isEmpty() ? model.getParticleIcon() : baked.get(0).getSprite();
        boolean glow = state.getLightEmission() > 0;
        float shade = glow ? 1.0f : SHADE[quad.face().ordinal()];
        int alpha = ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent() ? 115 : 255;
        int tint = baked.isEmpty() || !baked.get(0).isTinted() ? 0xFFFFFF : client.getBlockColors().getColor(state,
                null, null, baked.get(0).getTintIndex());
        int r = (int) (((tint >> 16) & 0xFF) * shade * 0.97f);
        int g = (int) (((tint >> 8) & 0xFF) * shade * 0.98f);
        int b = (int) Math.min(255, ((tint & 0xFF) * shade) + 6);
        float x0 = quad.x();
        float y0 = quad.y();
        float z0 = quad.z();
        float s = quad.size();
        float u0 = sprite.getU0();
        float u1 = sprite.getU1();
        float v0 = sprite.getV0();
        float v1 = sprite.getV1();
        float[][] corners = corners(quad.face(), x0, y0, z0, s);
        float[][] uv = {{u0, v1}, {u1, v1}, {u1, v0}, {u0, v0}};
        for (int i = 0; i < 4; i++) {
            out.vertex(corners[i][0], corners[i][1], corners[i][2]).color(r, g, b, alpha).uv(uv[i][0], uv[i][1])
                    .endVertex();
        }
    }

    private static float[][] corners(AppearanceGrid.Face face, float x, float y, float z, float s) {
        return switch (face) {
            case UP -> new float[][] {{x, y + s, z + s}, {x + s, y + s, z + s}, {x + s, y + s, z}, {x, y + s, z}};
            case DOWN -> new float[][] {{x, y, z}, {x + s, y, z}, {x + s, y, z + s}, {x, y, z + s}};
            case NORTH -> new float[][] {{x + s, y, z}, {x, y, z}, {x, y + s, z}, {x + s, y + s, z}};
            case SOUTH -> new float[][] {{x, y, z + s}, {x + s, y, z + s}, {x + s, y + s, z + s}, {x, y + s, z + s}};
            case WEST -> new float[][] {{x, y, z}, {x, y, z + s}, {x, y + s, z + s}, {x, y + s, z}};
            case EAST -> new float[][] {{x + s, y, z + s}, {x + s, y, z}, {x + s, y + s, z}, {x + s, y + s, z + s}};
        };
    }

    /**
     * Draws the mesh, if there is one, with depth tested and written: a solid model, not added light.
     *
     * @param modelView from the mesh's own cells (its extent's lowest corner at the origin) to the eye
     * @param projection the projection
     * @param alpha how opaque the whole is drawn
     * @param focused whether this is the console's focused view, the only one the primary path's glow is added in
     * @return whether anything was drawn
     */
    boolean draw(Matrix4f modelView, Matrix4f projection, float alpha, boolean focused) {
        if (buffer == null || closed) {
            return false;
        }
        if (meshPrimary) {
            if (!PhysicalPrimaryMesh.available()) {
                return false;
            }
            float height = bufferExtent == null ? 1f : bufferExtent.max().y() - bufferExtent.min().y() + 1f;
            return PhysicalPrimaryMesh.draw(buffer, glassBuffer, glowBuffer, modelView, projection, alpha, height,
                    focused);
        }
        ShaderInstance shader = GameRenderer.getPositionColorTexShader();
        if (shader == null) {
            return false;
        }
        RenderSystem.setShaderTexture(0, InventoryMenu.BLOCK_ATLAS);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // Only exposed faces are drawn, so both sides of each may be: no winding to get wrong.
        RenderSystem.disableCull();
        try {
            buffer.bind();
            buffer.drawWithShader(modelView, projection, shader);
            VertexBuffer.unbind();
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.disableBlend();
        }
        return true;
    }

    /**
     * Ends the shared builder's batch and frees what it rendered. {@code discard()} alone leaves it building, so the
     * next {@code begin()} would throw.
     */
    private static void abandonBatch() {
        if (BUILDER.building()) {
            BufferBuilder.RenderedBuffer rendered = BUILDER.endOrDiscardIfEmpty();
            if (rendered != null) {
                rendered.release();
            }
        }
    }

    /** @return the extent the drawn mesh was built from, null before the first */
    BlockRegion extent() {
        return bufferExtent;
    }

    /** @return the level of detail drawn, -1 before the first or when the hull is over every cap */
    int lod() {
        return lod;
    }

    /** @return whether the hull is too large for Physical mode at any level of detail */
    boolean tooLarge() {
        return tooLarge;
    }

    @Override
    public void close() {
        closed = true;
        if (meshing != null) {
            meshing.cancel(false);
            meshing = null;
        }
        if (builderOwner == this) {
            abandonBatch();
            builderOwner = null;
        }
        restart();
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        closeSideBuffers();
        bytes = 0;
        grid = null;
        pending = null;
    }
}
