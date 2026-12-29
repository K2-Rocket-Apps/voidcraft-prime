package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A warping ship's hull, made ready before she is seen (the owner's ask of 2026-12-29): every block face that can be
 * seen from outside her, with its own texture, its true direction and the shade its neighbours throw on it, built off
 * the render thread while her drive charges and kept on the graphics card. The warp's light is put on it as it is
 * drawn, four samples to a pixel, and it is laid over the picture where she is; so a ship of a million blocks a
 * thousand metres off is lit from what she is, not from what a coarse depth buffer says of her.
 *
 * <p>Until it is ready, or when anything of it fails, she looks as {@link WarpLight#hull} leaves her. Render thread
 * only, but for the building.
 */
final class WarpHullModel {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-hull");
    private static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.hullmodel"));
    private static final int SAMPLES = 4;
    /** How long a frame her blocks may be copied for, and pieces sent to the graphics card a frame. */
    private static final long COPY_NANOS = 3_000_000L;
    private static final int UPLOADS_A_FRAME = 1;
    private static final int PIECE_QUADS = 24_000;
    /** As many faces as are kept of one ship, and of all together; a ship with more is lit as she is drawn. */
    private static final int MOST_QUADS = 2_400_000;
    private static final int MOST_OF_ALL = 4_000_000;
    private static final long IDLE_NANOS = 2_000_000_000L;
    private static final int MOST_SHIPS = 9;
    /**
     * How long after the last of her chunks came in she is built again; how long after she was built, for a block that
     * changed, since a charging drive changes some all the time; and how long one not seen is kept.
     */
    private static final long SETTLE_NANOS = 1_000_000_000L;
    private static final long AGAIN_NANOS = 20_000_000_000L;
    private static final long KEEP_NANOS = 90_000_000_000L;

    private static final Map<Long, Hull> HULLS = new HashMap<>();
    /** A builder's memory is never given back, so these few serve every hull. */
    private static final int BUILDERS = 3;
    private static final ArrayBlockingQueue<BufferBuilder> SPARE = new ArrayBlockingQueue<>(BUILDERS);
    private static int builders;
    private static ExecutorService worker;
    private static Target target;
    /** What is left of this frame's time for copying blocks, and of its uploads, for all ships together. */
    private static long copyLeft;
    private static int uploadsLeft;
    private static boolean failed;

    private WarpHullModel() {
    }

    /** One ship: what is drawn of her now, and what is being made. */
    private static final class Hull {
        private final Level level;
        private BlockRegion box;
        private List<VertexBuffer> pieces = List.of();
        private BlockPos origin = BlockPos.ZERO;
        private Making making;
        private long used = System.nanoTime();
        private long built;
        private boolean changed;
        private long came;
        private boolean tooBig;
        private int quads;

        private Hull(Level level) {
            this.level = level;
        }
    }

    /** One full builder's faces, and the builder, which is used again once they are on the graphics card. */
    private record Piece(BufferBuilder builder, BufferBuilder.RenderedBuffer faces) {
    }

    /** A hull being made: her blocks copied a few sections a frame, then gone through off the thread. */
    private static final class Making {
        private final BlockRegion box;
        private final RenderRegionCache cache = new RenderRegionCache();
        private final List<RenderChunkRegion> regions = new ArrayList<>();
        private final List<SectionPos> places = new ArrayList<>();
        private final ConcurrentLinkedQueue<Piece> made = new ConcurrentLinkedQueue<>();
        private final List<VertexBuffer> up = new ArrayList<>();
        private final long began = System.nanoTime();
        private int section;
        private CompletableFuture<Integer> work;
        private volatile boolean dropped;

        private Making(BlockRegion box) {
            this.box = box;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Making

    /** Once a frame, before anything is drawn. */
    static void begin() {
        copyLeft = COPY_NANOS;
        uploadsLeft = UPLOADS_A_FRAME;
    }

    /**
     * Has her hull ready, or goes on making it: called every frame she may soon be, or is, seen from outside.
     *
     * @param level the client level
     * @param ship the ship's client id
     */
    static void prepare(Level level, long ship) {
        if (!ON || failed || level == null || WarpShaders.model == null || WarpShaders.lay == null
                || RenderPass.secondary() || SpaceVisualSettings.shaderPackActive()) {
            return;
        }
        Hull hull = HULLS.get(ship);
        if (hull == null || hull.level != level) {
            if (hull != null) {
                drop(hull);
            }
            if (HULLS.size() >= MOST_SHIPS) {
                return;
            }
            hull = new Hull(level);
            HULLS.put(ship, hull);
        }
        long now = System.nanoTime();
        hull.used = now;
        try {
            if (hull.making == null) {
                Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
                boolean fresh = extent.isPresent() && !extent.get().equals(hull.box);
                boolean stale = hull.changed && now - hull.built > AGAIN_NANOS
                        || hull.came != 0 && now - hull.came > SETTLE_NANOS;
                if (extent.isEmpty() || !fresh && !stale || hull.tooBig && !fresh) {
                    return;
                }
                hull.changed = false;
                hull.came = 0;
                hull.box = extent.get();
                hull.making = new Making(extent.get());
            }
            goOn(hull, ship);
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    private static void goOn(Hull hull, long ship) {
        Making making = hull.making;
        BlockRegion box = making.box;
        if (making.work == null) {
            int x0 = SectionPos.blockToSectionCoord(box.min().x());
            int y0 = SectionPos.blockToSectionCoord(box.min().y());
            int z0 = SectionPos.blockToSectionCoord(box.min().z());
            int nx = SectionPos.blockToSectionCoord(box.max().x()) - x0 + 1;
            int ny = SectionPos.blockToSectionCoord(box.max().y()) - y0 + 1;
            int nz = SectionPos.blockToSectionCoord(box.max().z()) - z0 + 1;
            int all = nx * ny * nz;
            long from0 = System.nanoTime();
            for (; making.section < all && System.nanoTime() - from0 < copyLeft; making.section++) {
                int s = making.section;
                // Column by column, so that a chunk's copy is used and done with.
                SectionPos at = SectionPos.of(x0 + s / ny % nx, y0 + s % ny, z0 + s / (ny * nx));
                BlockPos from = at.origin();
                RenderChunkRegion region = making.cache.createRegion(hull.level, from.offset(-1, -1, -1),
                        from.offset(16, 16, 16), 1);
                if (region != null) {
                    making.regions.add(region);
                    making.places.add(at);
                }
            }
            copyLeft -= System.nanoTime() - from0;
            if (making.section >= all) {
                making.work = CompletableFuture.supplyAsync(() -> build(making), worker());
            }
            return;
        }
        if ((long) making.up.size() * PIECE_QUADS > MOST_QUADS) {
            // Too many already: no more of her goes to the graphics card.
            making.dropped = true;
        }
        for (; uploadsLeft > 0 && !making.dropped; uploadsLeft--) {
            Piece next = making.made.poll();
            if (next == null) {
                break;
            }
            VertexBuffer piece = new VertexBuffer(VertexBuffer.Usage.STATIC);
            piece.bind();
            piece.upload(next.faces());
            VertexBuffer.unbind();
            SPARE.offer(next.builder());
            making.up.add(piece);
        }
        if (making.work.isDone() && (making.dropped || making.made.isEmpty())) {
            letGo(making);
            int quads = making.dropped ? -1 : making.work.join();
            hull.making = null;
            hull.built = System.nanoTime();
            hull.tooBig = quads < 0;
            if (quads < 0) {
                making.up.forEach(VertexBuffer::close);
                // What is kept of her is of a hull she no longer has.
                hull.pieces.forEach(VertexBuffer::close);
                hull.pieces = List.of();
                hull.quads = 0;
                LOGGER.info("WARP-HULL ship={} has too many faces to keep; she is lit as she is drawn", ship);
                return;
            }
            hull.pieces.forEach(VertexBuffer::close);
            hull.pieces = making.up;
            hull.quads = quads;
            makeRoom(hull);
            hull.origin = new BlockPos(box.min().x(), box.min().y(), box.min().z());
            LOGGER.info("WARP-HULL ship={} ready: {} faces in {} pieces, {} ms", ship, quads, making.up.size(),
                    (System.nanoTime() - making.began) / 1_000_000);
        }
    }

    /** Gives back the pieces that will not be sent to the graphics card, and their builders. */
    private static void letGo(Making making) {
        for (Piece left = making.made.poll(); left != null; left = making.made.poll()) {
            left.faces().release();
            SPARE.offer(left.builder());
        }
    }

    /** Lets the ships go that were not drawn for longest, while all together have too many faces. */
    private static void makeRoom(Hull fresh) {
        long now = System.nanoTime();
        while (HULLS.values().stream().mapToLong(hull -> hull.quads).sum() > MOST_OF_ALL) {
            Hull oldest = null;
            for (Hull hull : HULLS.values()) {
                if (hull != fresh && now - hull.used > IDLE_NANOS && (oldest == null || hull.used < oldest.used)) {
                    oldest = hull;
                }
            }
            if (oldest == null) {
                return;
            }
            drop(oldest);
            HULLS.values().remove(oldest);
        }
    }

    private static ExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "voidcraft-warp-hull");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });
        }
        return worker;
    }

    /** Off the thread: which of her blocks space reaches, then their faces. @return how many, -1 for too many */
    private static int build(Making making) {
        BlockRegion box = making.box;
        int bx = box.min().x();
        int by = box.min().y();
        int bz = box.min().z();
        int sx = box.max().x() - bx + 1;
        int sy = box.max().y() - by + 1;
        int sz = box.max().z() - bz + 1;
        if (making.dropped || (long) (sx + 2) * (sy + 2) * (sz + 2) > HullShell.MOST_CELLS) {
            return -1;
        }
        HullShell shell = new HullShell(sx, sy, sz);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int r = 0; r < making.regions.size() && !making.dropped; r++) {
            BlockPos from = making.places.get(r).origin();
            RenderChunkRegion region = making.regions.get(r);
            for (int i = 0; i < 4096; i++) {
                at.set(from.getX() + (i & 15), from.getY() + (i >> 8), from.getZ() + (i >> 4 & 15));
                if (inside(box, at) && region.getBlockState(at).isSolidRender(region, at)) {
                    shell.block(at.getX() - bx, at.getY() - by, at.getZ() - bz);
                }
            }
        }
        if (making.dropped) {
            return -1;
        }
        shell.flood();
        Faces faces = new Faces(making, shell, bx, by, bz);
        ModelBlockRenderer renderer = Minecraft.getInstance().getBlockRenderer().getModelRenderer();
        RandomSource random = RandomSource.create();
        PoseStack poses = new PoseStack();
        ModelBlockRenderer.enableCaching();
        try {
            for (int r = 0; r < making.regions.size() && !making.dropped; r++) {
                BlockPos from = making.places.get(r).origin();
                Unshaded region = new Unshaded(making.regions.get(r));
                for (int i = 0; i < 4096; i++) {
                    at.set(from.getX() + (i & 15), from.getY() + (i >> 8), from.getZ() + (i >> 4 & 15));
                    int x = at.getX() - bx;
                    int y = at.getY() - by;
                    int z = at.getZ() - bz;
                    if (!inside(box, at) || !shell.seen(x, y, z)) {
                        continue;
                    }
                    BlockState state = region.getBlockState(at);
                    if (state.getRenderShape() != RenderShape.MODEL
                            || ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent()) {
                        continue;
                    }
                    faces.block(x, y, z, WarpWindows.shines(state));
                    poses.pushPose();
                    poses.translate(x, y, z);
                    renderer.tesselateBlock(region, Minecraft.getInstance().getBlockRenderer().getBlockModel(state),
                            state, at, poses, faces, true, random, state.getSeed(at), OverlayTexture.NO_OVERLAY);
                    poses.popPose();
                    if (faces.total > MOST_QUADS) {
                        return -1;
                    }
                }
                making.regions.set(r, null);
            }
            faces.finish();
        } catch (CancellationException gone) {
            return -1;
        } finally {
            ModelBlockRenderer.clearCache();
            faces.abandon();
        }
        return faces.total;
    }

    private static boolean inside(BlockRegion box, BlockPos at) {
        return at.getX() >= box.min().x() && at.getY() >= box.min().y() && at.getZ() >= box.min().z()
                && at.getX() <= box.max().x() && at.getY() <= box.max().y() && at.getZ() <= box.max().z();
    }

    /** Takes a block's quads as they are made, and keeps those that look on space. */
    private static final class Faces implements VertexConsumer {
        private final Making making;
        private final HullShell shell;
        private final int bx;
        private final int by;
        private final int bz;
        private final float[] v = new float[4 * 9];
        private BufferBuilder builder;
        private int corner;
        private int held;
        private int total;
        private int x;
        private int y;
        private int z;
        private boolean lamp;

        private Faces(Making making, HullShell shell, int bx, int by, int bz) {
            this.making = making;
            this.shell = shell;
            this.bx = bx;
            this.by = by;
            this.bz = bz;
        }

        private void block(int atX, int atY, int atZ, boolean shines) {
            x = atX;
            y = atY;
            z = atZ;
            lamp = shines;
            corner = 0;
        }

        @Override
        public VertexConsumer vertex(double px, double py, double pz) {
            put(0, px);
            put(1, py);
            put(2, pz);
            return this;
        }

        private void put(int part, double value) {
            v[corner * 9 + part] = (float) value;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            put(3, (r << 16 | g << 8 | b) & 0xFFFFFF);
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float w) {
            put(4, u);
            put(5, w);
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int w) {
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int w) {
            return this;
        }

        @Override
        public VertexConsumer normal(float nx, float ny, float nz) {
            put(6, nx);
            put(7, ny);
            put(8, nz);
            return this;
        }

        @Override
        public void endVertex() {
            if (++corner == 4) {
                corner = 0;
                quad();
            }
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            // Every quad brings its own.
        }

        @Override
        public void unsetDefaultColor() {
            // None is kept.
        }

        private void quad() {
            Direction out = Direction.getNearest(v[6], v[7], v[8]);
            if (!shell.open(x, y, z)
                    && !shell.open(x + out.getStepX(), y + out.getStepY(), z + out.getStepZ())) {
                return;
            }
            if (builder == null) {
                builder = spare();
                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL);
            }
            for (int c = 0; c < 4; c++) {
                int i = c * 9;
                int rgb = (int) v[i + 3];
                builder.vertex(v[i], v[i + 1], v[i + 2]).uv(v[i + 4], v[i + 5])
                        .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, lamp ? 255 : 0)
                        .normal(v[i + 6], v[i + 7], v[i + 8]).endVertex();
            }
            total++;
            if (++held >= PIECE_QUADS) {
                finish();
            }
        }

        private BufferBuilder spare() {
            try {
                while (!making.dropped) {
                    if (SPARE.isEmpty() && builders < BUILDERS) {
                        builders++;
                        return new BufferBuilder(1 << 20);
                    }
                    BufferBuilder next = SPARE.poll(200, TimeUnit.MILLISECONDS);
                    if (next != null) {
                        return next;
                    }
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            throw new CancellationException("the ship is gone");
        }

        /** Gives back a builder that is still being filled: there were too many faces, or something failed. */
        private void abandon() {
            if (builder != null) {
                builder.end().release();
                SPARE.offer(builder);
                builder = null;
                held = 0;
            }
        }

        private void finish() {
            if (builder != null) {
                making.made.add(new Piece(builder, builder.end()));
                builder = null;
                held = 0;
            }
        }
    }

    /** Her blocks as they stand, with no side of a block shaded for the way it faces: the warp's light does that. */
    private record Unshaded(RenderChunkRegion region) implements BlockAndTintGetter {
        @Override
        public float getShade(Direction direction, boolean shade) {
            return 1;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return region.getLightEngine();
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return region.getBlockTint(pos, resolver);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return region.getBlockEntity(pos);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return region.getBlockState(pos);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return region.getFluidState(pos);
        }

        @Override
        public int getHeight() {
            return region.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return region.getMinBuildHeight();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Keeping

    /** A block changed: a ship it is in is built again, though not at once. */
    static void changed(BlockPos at) {
        for (Hull hull : HULLS.values()) {
            if (hull.box != null && inside(hull.box, at)) {
                hull.changed = true;
            }
        }
    }

    /** A chunk came in: a ship it is part of was not whole when she was built. */
    static void came(int chunkX, int chunkZ) {
        for (Hull hull : HULLS.values()) {
            BlockRegion box = hull.box;
            if (box != null && chunkX >= box.min().x() >> 4 && chunkX <= box.max().x() >> 4
                    && chunkZ >= box.min().z() >> 4 && chunkZ <= box.max().z() >> 4) {
                hull.came = System.nanoTime();
            }
        }
    }

    /** Once a client tick: ships not seen for a while are let go, and all of them with their level. */
    static void tick(Level level) {
        long now = System.nanoTime();
        for (Iterator<Hull> all = HULLS.values().iterator(); all.hasNext();) {
            Hull hull = all.next();
            if (hull.level != level || now - hull.used > KEEP_NANOS) {
                drop(hull);
                all.remove();
            }
        }
        if (HULLS.isEmpty() && target != null) {
            target.close();
            target = null;
        }
    }

    /** Forgets everything: the block textures were stitched anew, and every face points into them. */
    static void clear() {
        HULLS.values().forEach(WarpHullModel::drop);
        HULLS.clear();
        failed = false;
    }

    private static void drop(Hull hull) {
        hull.pieces.forEach(VertexBuffer::close);
        hull.pieces = List.of();
        if (hull.making != null) {
            hull.making.dropped = true;
            hull.making.up.forEach(VertexBuffer::close);
            Making gone = hull.making;
            if (gone.work != null) {
                gone.work.whenComplete((faces, failure) -> RenderSystem.recordRenderCall(() -> letGo(gone)));
            }
            hull.making = null;
        }
    }

    private static void fail(Throwable failure) {
        LOGGER.error("The warping hull's own model failed; hulls are lit as they are drawn until a reload", failure);
        HULLS.values().forEach(WarpHullModel::drop);
        HULLS.clear();
        failed = true;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Drawing

    /** What she is drawn into: four samples to a pixel, and the same picture with them brought together. */
    private static final class Target {
        private final int width;
        private final int height;
        private final int many = GL30.glGenFramebuffers();
        private final int manyColour = GL30.glGenRenderbuffers();
        private final int manyDepth = GL30.glGenRenderbuffers();
        private final int one = GL30.glGenFramebuffers();
        private final int colour = GL11.glGenTextures();
        private final int depth = GL11.glGenTextures();

        private Target(int width, int height) {
            this.width = width;
            this.height = height;
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, manyColour);
            GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, SAMPLES, GL11.GL_RGBA8, width, height);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, manyDepth);
            GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, SAMPLES, GL14.GL_DEPTH_COMPONENT24, width,
                    height);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, many);
            GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER,
                    manyColour);
            GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER,
                    manyDepth);
            int first = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            texture(colour, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            texture(depth, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, one);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colour, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
            int second = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (first != GL30.GL_FRAMEBUFFER_COMPLETE || second != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("hull target incomplete: " + first + ", " + second);
            }
        }

        private void texture(int id, int inside, int form, int type) {
            GlStateManager._bindTexture(id);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, inside, width, height, 0, form, type, (java.nio.ByteBuffer) null);
            GlStateManager._bindTexture(0);
        }

        private void close() {
            GL30.glDeleteFramebuffers(many);
            GL30.glDeleteFramebuffers(one);
            GL30.glDeleteRenderbuffers(manyColour);
            GL30.glDeleteRenderbuffers(manyDepth);
            GlStateManager._deleteTexture(colour);
            GlStateManager._deleteTexture(depth);
        }
    }

    /** Where the ship drawn now is drawn instead of where this client has her, ship space to the world; or null. */
    private static Matrix4dc elsewhere;

    /** @return where she is drawn now, ship space to the world */
    static Optional<Matrix4dc> toWorld(Level level, long ship) {
        return elsewhere != null ? Optional.of(elsewhere) : VsClientShipTransforms.renderShipToWorld(level, ship);
    }

    /** Draws with her hull at {@code toWorld}, whether or not she is there, or here at all. */
    static void at(Matrix4dc toWorld, Runnable what) {
        elsewhere = toWorld;
        try {
            what.run();
        } finally {
            elsewhere = null;
        }
    }

    /**
     * Draws her, lit, over the picture, when she is ready.
     *
     * @param context the frame
     * @param ship the ship, null when this client has no hull of hers
     * @param light sets the light's own uniforms, the same as {@code warp_hull}'s
     * @param amount how much of her light is the warp's, 0 to 1
     */
    static void draw(WorldRenderContext context, Long ship, java.util.function.Consumer<ShaderInstance> light,
            double amount) {
        if (ship == null || RenderPass.secondary() || VsShipHide.hides(ship)) {
            return;
        }
        Level level = Minecraft.getInstance().level;
        prepare(level, ship);
        Hull hull = HULLS.get(ship);
        ShaderInstance shader = WarpShaders.model;
        ShaderInstance lay = WarpShaders.lay;
        if (failed || hull == null || hull.pieces.isEmpty() || shader == null || lay == null) {
            return;
        }
        Optional<Matrix4dc> toWorld = toWorld(level, ship);
        if (toWorld.isEmpty()) {
            return;
        }
        var main = Minecraft.getInstance().getMainRenderTarget();
        try {
            if (target == null || target.width != main.width || target.height != main.height) {
                if (target != null) {
                    target.close();
                }
                target = null;
                target = new Target(main.width, main.height);
            }
            Vec3 camera = context.camera().getPosition();
            Matrix4f here = new Matrix4f(new Matrix4d().translation(-camera.x, -camera.y, -camera.z)
                    .mul(toWorld.get()).translate(hull.origin.getX(), hull.origin.getY(), hull.origin.getZ()));
            Matrix4f view = new Matrix4f(context.matrixStack().last().pose()).mul(here);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.many);
            RenderSystem.viewport(0, 0, target.width, target.height);
            RenderSystem.depthMask(true);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.clearColor(0, 0, 0, 0);
            RenderSystem.clearDepth(1);
            RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();
            Minecraft.getInstance().getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS).setFilter(false, true);
            RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
            light.accept(shader);
            shader.safeGetUniform("Here").set(here);
            RenderSystem.setShader(() -> shader);
            RenderSystem.disableBlend();
            for (VertexBuffer piece : hull.pieces) {
                piece.bind();
                piece.drawWithShader(view, context.projectionMatrix(), shader);
            }
            VertexBuffer.unbind();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.many);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.one);
            GL30.glBlitFramebuffer(0, 0, target.width, target.height, 0, 0, target.width, target.height,
                    GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            main.bindWrite(true);
            lay(context, lay, amount);
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
        } finally {
            main.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /** Lays her over the picture, behind whatever stands in front of her. */
    private static void lay(WorldRenderContext context, ShaderInstance shader, double amount) {
        Matrix4f projection = context.projectionMatrix();
        shader.setSampler("Hull", target.colour);
        shader.setSampler("HullDepth", target.depth);
        shader.setSampler("Depth", WarpLight.depthCopy());
        shader.safeGetUniform("Reach").set(projection.m22(), projection.m32());
        shader.safeGetUniform("Amount").set((float) Math.min(1, amount));
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        WarpGpu.declareBlend();
        RenderSystem.enableBlend();
        RenderSystem.setShader(() -> shader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
        buffer.vertex(-1, -1, 0).endVertex();
        buffer.vertex(3, -1, 0).endVertex();
        buffer.vertex(-1, 3, 0).endVertex();
        BufferUploader.drawWithShader(buffer.end());
    }
}
