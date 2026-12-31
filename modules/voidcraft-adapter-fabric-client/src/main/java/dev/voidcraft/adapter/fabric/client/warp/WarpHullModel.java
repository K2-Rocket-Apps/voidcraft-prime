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
import dev.voidcraft.adapter.fabric.client.farhull.BreachHullBlocks;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.farhull.VsClientNearHulls;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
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
 * the render thread and kept on the graphics card. The warp's light is put on it as it is drawn, four samples to a
 * pixel, and it is laid over the picture where she is; so a ship of a million blocks a thousand metres off is lit from
 * what she is, not from what a coarse depth buffer says of her.
 *
 * <p>It is made once, a little at a time, when she is first near ({@link #ahead}), and stays from one warp to the next.
 * After that only the parts whose blocks changed are made again ({@link HullParts}): the old ones are drawn until the
 * new ones are all there. A ship is let go when the room is needed for others, or when this client leaves the server.
 *
 * <p>Until it is ready, or when anything of it fails, she looks as {@link WarpLight#hull} leaves her. Render thread
 * only, but for the building.
 */
final class WarpHullModel {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-hull");
    private static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.hullmodel"));
    private static final int SAMPLES = 4;
    /**
     * How long a part of a hull is, blocks (16, 32, 64, 128): see {@link HullParts}. Of the USS Cosco, 32 makes 284
     * parts to draw, and a hit five blocks wide makes 4 in 100 of her again; 64 makes 76, and 8 in 100.
     */
    private static final int PART = Integer.getInteger("voidcraft.warp.hullpart", 32);
    /** How long a frame her blocks may be copied for, and pieces sent to the graphics card a frame. */
    private static final long COPY_NANOS = 3_000_000L;
    private static final int PIECE_QUADS = 24_000;
    /** As many faces as are sent to the graphics card a frame, of all ships: one full piece, or many small ones. */
    private static final int UPLOAD_QUADS = PIECE_QUADS;
    /** While nobody charges, the time a frame that hulls may be made ready in. */
    private static final long AHEAD_NANOS = 500_000L;
    /** As many faces as are kept of one ship, of all together, and of all together while most are not seen. */
    private static final int MOST_QUADS = 2_400_000;
    private static final int MOST_OF_ALL = 4_000_000;
    private static final int MOST_KEPT = 2_600_000;
    private static final long IDLE_NANOS = 2_000_000_000L;
    private static final int MOST_SHIPS = 9;
    /**
     * How long after the last of her chunks came in she is read again; and how long after she was last made, for a
     * block that changed: soon when she is about to be seen, and seldom when not, since lamps change all the time.
     */
    private static final long SETTLE_NANOS = 1_000_000_000L;
    private static final long SOON_NANOS = 3_000_000_000L;
    private static final long SELDOM_NANOS = 20_000_000_000L;
    /** How long a hull not seen is safe from being let go for room, and how long one is kept whose ship is gone. */
    private static final long SAFE_NANOS = 90_000_000_000L;
    private static final long GONE_NANOS = 600_000_000_000L;
    /** The picture she is drawn into is big, and is given back when nothing was drawn for this long. */
    private static final long TARGET_NANOS = 10_000_000_000L;
    /** How near a ship must be to be made ready before she charges, metres, and how often that is looked at. */
    private static final double NEAR = 700;
    private static final long LOOK_NANOS = 1_000_000_000L;

    /** How long the model of a ship of a break-in is kept that is not drawn. */
    private static final long GUEST_NANOS = 20_000_000_000L;

    private static final Map<Long, Hull> HULLS = new HashMap<>();
    /** The ships of a break-in the engine does not hold yet, made from the outside blocks the server sent of them. */
    private static final Map<Long, Hull> GUESTS = new HashMap<>();
    /** A builder's memory is never given back, so these few serve every hull. */
    private static final int BUILDERS = 3;
    private static final ArrayBlockingQueue<BufferBuilder> SPARE = new ArrayBlockingQueue<>(BUILDERS);
    private static int builders;
    private static ExecutorService worker;
    private static Target target;
    /** What is left of this frame's time for copying blocks, and of its uploads, for all ships together. */
    private static long copyLeft;
    private static int uploadQuadsLeft;
    private static long drawn;
    private static long looked;
    private static List<Long> near = List.of();
    /** Ships let go for room: they are not made ready again until they are really wanted. */
    private static final Set<Long> LET_GO = new HashSet<>();
    private static boolean failed;

    private WarpHullModel() {
    }

    /** One ship: what is drawn of her now, what it was made from, and what is being made. */
    private static final class Hull {
        private Level level;
        private HullParts parts = new HullParts(PART);
        private final Map<Long, Part> pieces = new HashMap<>();
        /** Every face is measured from here, whatever her box does, so that parts can stay as they are. */
        private BlockPos origin;
        private BlockRegion box;
        /** The chunk columns she has blocks in; empty when that is not known. The rest of her box is never sent. */
        private LongSet columns = LongSets.EMPTY_SET;
        /** Sections not read, since their chunk was not here and could still be hers; and when one last was not. */
        private final LongOpenHashSet later = new LongOpenHashSet();
        private long laterAt;
        private final LongOpenHashSet dirty = new LongOpenHashSet();
        /** Parts to be made again once all their chunks are here; until then the old ones are drawn. */
        private final LongOpenHashSet owed = new LongOpenHashSet();
        private Making making;
        private long used = System.nanoTime();
        private long built;
        private long came;
        private boolean tooBig;
        private long tooBigAt;
        /** Which of the blocks sent of her it is made from, when it is not from the engine's; and their bounds. */
        private long version;
        private BlockCell low;
        private BlockCell high;

        private Hull(Level level) {
            this.level = level;
        }

        private int quads() {
            return pieces.values().stream().mapToInt(Part::quads).sum();
        }
    }

    /** One part of a hull, on the graphics card. */
    private record Part(List<VertexBuffer> buffers, int quads) {
        private void close() {
            buffers.forEach(VertexBuffer::close);
        }
    }

    /** One full builder's faces, the part they are of, and the builder, used again once they are uploaded. */
    private record Piece(long part, int quads, BufferBuilder builder, BufferBuilder.RenderedBuffer faces) {
    }

    /**
     * Parts of a hull being made: the sections that may have changed are copied a few a frame, gone through off the
     * thread for the parts they touch, then the rest of those parts is copied and their faces are made.
     */
    private static final class Making {
        private final BlockRegion box;
        private final HullParts parts;
        private final BlockPos origin;
        private final RenderRegionCache cache = new RenderRegionCache();
        /** The sections copied; one with nothing in or round it has no region. */
        private final Map<Long, BlockAndTintGetter> regions = new HashMap<>();
        /** The sections whose chunk was not here when they were to be copied: they are not read as air. */
        private final LongOpenHashSet absent = new LongOpenHashSet();
        private final ConcurrentLinkedQueue<Piece> made = new ConcurrentLinkedQueue<>();
        private final Map<Long, Part> up = new HashMap<>();
        private final long began = System.nanoTime();
        private long[] read;
        private int section;
        private CompletableFuture<LongSet> plan;
        private LongSet again;
        private CompletableFuture<Integer> work;
        private volatile boolean dropped;

        private Making(BlockRegion box, HullParts parts, BlockPos origin, long[] read) {
            this.box = box;
            this.parts = parts;
            this.origin = origin;
            this.read = read;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Making

    /** Once a frame, before anything is drawn. */
    static void begin() {
        copyLeft = COPY_NANOS;
        uploadQuadsLeft = UPLOAD_QUADS;
    }

    /**
     * Has her hull ready, or goes on making it: called every frame she may soon be, or is, seen from outside.
     *
     * @param level the client level
     * @param ship the ship's client id
     */
    static void prepare(Level level, long ship) {
        prepare(level, ship, true);
    }

    /**
     * Once a frame while nobody here charges: makes the ship the player is aboard ready, and those near, one at a time
     * and in a small part of the frame, so that a warp finds them done.
     *
     * @param level the client level
     * @param aboard the ship the player is aboard, or null
     * @param at the player
     */
    static void ahead(Level level, Long aboard, Vec3 at) {
        if (!usable(level)) {
            return;
        }
        copyLeft = Math.min(copyLeft, AHEAD_NANOS);
        if (aboard != null) {
            prepare(level, aboard, false);
            Hull hull = HULLS.get(aboard);
            if (hull != null && hull.making != null) {
                return;
            }
        }
        long now = System.nanoTime();
        if (now - looked > LOOK_NANOS) {
            looked = now;
            near = VsClientShipTransforms.shipsNear(level, at.x, at.y, at.z, NEAR);
        }
        for (long ship : near) {
            Hull hull = HULLS.get(ship);
            boolean fresh = hull == null && HULLS.size() < MOST_SHIPS && !LET_GO.contains(ship);
            if (fresh || hull != null && (hull.making != null || hull.built == 0 && !hull.tooBig)) {
                prepare(level, ship, false);
                // One that cannot be begun (no blocks, or none here yet) does not keep the next from being made.
                Hull begun = HULLS.get(ship);
                if (begun != null && begun.making != null) {
                    return;
                }
            }
        }
    }

    private static boolean usable(Level level) {
        return ON && !failed && level != null && WarpShaders.model != null && WarpShaders.lay != null
                && !RenderPass.secondary() && !SpaceVisualSettings.shaderPackActive();
    }

    private static void prepare(Level level, long ship, boolean soon) {
        if (!usable(level)) {
            return;
        }
        Hull hull = HULLS.get(ship);
        if (hull == null) {
            // No room is made, and no ship let go, for one that is not here.
            if (VsClientShipTransforms.blockExtent(level, ship).isEmpty()) {
                return;
            }
            while (HULLS.size() >= MOST_SHIPS) {
                if (!letOneGo(null)) {
                    return;
                }
            }
            hull = new Hull(level);
            HULLS.put(ship, hull);
            LET_GO.remove(ship);
        }
        long now = System.nanoTime();
        hull.used = now;
        try {
            if (hull.making == null && !start(hull, level, ship, now, soon)) {
                return;
            }
            goOn(hull, ship, soon);
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    /**
     * Has a ship of a break-in ready from the outside blocks the server sent of her, or goes on making it: called every
     * frame from when they are all here, so that she is done long before she is near.
     *
     * @param level the client level: only the tint of grass and water is its
     * @param sent her blocks
     */
    static void prepareGuest(Level level, BreachHullBlocks sent) {
        if (!usable(level) || !sent.complete()) {
            return;
        }
        // Let go of for the room, once the engine has her and she is drawn from its blocks: not made a second time.
        if (!GUESTS.containsKey(sent.id()) && engineDraws(sent.id())) {
            return;
        }
        Hull hull = GUESTS.computeIfAbsent(sent.id(), id -> new Hull(level));
        hull.used = System.nanoTime();
        try {
            if (hull.making == null) {
                if (hull.version == sent.version()) {
                    return;
                }
                // Another shell may be small enough where the last was not, and one of another size is another ship
                // altogether: nothing of the last is any good for either.
                if (hull.tooBig || hull.box != null && !(sent.min().equals(hull.low) && sent.max().equals(hull.high))) {
                    empty(hull);
                }
                hull.version = sent.version();
                hull.low = sent.min();
                hull.high = sent.max();
                hull.box = BlockRegion.between(sent.min(), sent.max());
                if (hull.origin == null) {
                    hull.origin = new BlockPos(sent.min().x() & ~15, sent.min().y() & ~15, sent.min().z() & ~15);
                }
                long[] all = HullParts.beyond(null, hull.box).toLongArray();
                Making making = new Making(hull.box, hull.parts, hull.origin, all);
                Sent blocks = new Sent(sent, level, Minecraft.getInstance().gameRenderer.getMainCamera()
                        .getBlockPosition());
                for (long at : all) {
                    making.regions.put(at, null);
                }
                for (BreachHullBlocks.Section section : sent.sections()) {
                    making.regions.put(SectionPos.asLong(section.min().x() >> 4, section.min().y() >> 4,
                            section.min().z() >> 4), blocks);
                }
                hull.making = making;
            }
            goOn(hull, sent.id(), true);
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    /** Begins to read what may have changed of her. @return whether there is anything to do */
    private static boolean start(Hull hull, Level level, long ship, long now, boolean soon) {
        Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
        if (extent.isEmpty()) {
            return false;
        }
        BlockRegion box = extent.get();
        boolean fresh = !box.equals(hull.box);
        if (hull.box != null && (hull.level != level || fresh && apart(hull.box, box))) {
            // Another level's copy of her, or another place in the yard: all of it is read, and what is the same stays.
            if (apart(hull.box, box)) {
                empty(hull);
            }
            hull.dirty.addAll(HullParts.beyond(null, box));
        }
        hull.level = level;
        // What was left for a chunk that never came is asked about again: it may be known by now to be none of hers.
        if (!hull.later.isEmpty() && now - hull.laterAt >= SELDOM_NANOS) {
            hull.dirty.addAll(hull.later);
            hull.later.clear();
        }
        // One found too big is tried again when her box or her chunks have changed, and not sooner than seldom.
        if (hull.tooBig && (now - hull.tooBigAt < SELDOM_NANOS || !fresh && hull.came == 0)
                || !hull.tooBig && !fresh && hull.dirty.isEmpty()
                || hull.built != 0 && now - hull.built < (soon ? SOON_NANOS : SELDOM_NANOS)
                || hull.built != 0 && hull.came != 0 && now - hull.came < SETTLE_NANOS) {
            return false;
        }
        if (fresh || hull.tooBig) {
            hull.dirty.addAll(HullParts.beyond(hull.tooBig ? null : hull.box, box));
            hull.tooBig = false;
        }
        hull.columns = VsClientNearHulls.activeColumns(level, ship);
        LongArrayList read = new LongArrayList();
        for (long at : hull.dirty) {
            int x = SectionPos.x(at);
            int z = SectionPos.z(at);
            // A chunk that is not here is no hole in her: it is read when it comes.
            if (!touches(box, at)) {
                continue;
            }
            if (here(level, hull.columns, x, z)) {
                read.add(at);
            } else {
                hull.later.add(at);
                hull.laterAt = now;
            }
        }
        hull.dirty.clear();
        hull.came = 0;
        hull.box = box;
        if (hull.origin == null) {
            hull.origin = new BlockPos(box.min().x() & ~15, box.min().y() & ~15, box.min().z() & ~15);
        }
        if (read.isEmpty() && hull.box.equals(hull.parts.box())) {
            return false;
        }
        // Column by column, so that a chunk's copy is used and done with.
        read.sort((a, b) -> SectionPos.x(a) != SectionPos.x(b) ? Integer.compare(SectionPos.x(a), SectionPos.x(b))
                : Integer.compare(SectionPos.z(a), SectionPos.z(b)));
        hull.making = new Making(box, hull.parts, hull.origin, read.toLongArray());
        return true;
    }

    private static boolean here(Level level, LongSet columns, int x, int z) {
        return HullParts.told(level.getChunkSource().hasChunk(x, z), columns, ChunkPos.asLong(x, z));
    }

    /** @return whether a section's chunk is here; all that was sent of a guest is */
    private static boolean here(Hull hull, long section) {
        return hull.low != null || here(hull.level, hull.columns, SectionPos.x(section), SectionPos.z(section));
    }

    private static boolean apart(BlockRegion a, BlockRegion b) {
        return a.min().x() > b.max().x() || b.min().x() > a.max().x() || a.min().z() > b.max().z()
                || b.min().z() > a.max().z() || a.min().y() > b.max().y() || b.min().y() > a.max().y();
    }

    private static boolean touches(BlockRegion box, long section) {
        int x = SectionPos.x(section);
        int y = SectionPos.y(section);
        int z = SectionPos.z(section);
        return x >= box.min().x() >> 4 && x <= box.max().x() >> 4 && y >= box.min().y() >> 4
                && y <= box.max().y() >> 4 && z >= box.min().z() >> 4 && z <= box.max().z() >> 4;
    }

    /** Copies the sections still to be copied while the frame has time. @return whether all are */
    private static boolean copy(Hull hull, Making making) {
        long from0 = System.nanoTime();
        for (; making.section < making.read.length && System.nanoTime() - from0 < copyLeft; making.section++) {
            long at = making.read[making.section];
            if (!here(hull, at)) {
                // Gone since she was begun: it is read when it comes again ({@link #came}).
                making.absent.add(at);
                hull.later.add(at);
                hull.laterAt = System.nanoTime();
            } else if (!making.regions.containsKey(at) && !making.absent.contains(at)) {
                BlockPos from = SectionPos.of(at).origin();
                making.regions.put(at, making.cache.createRegion(hull.level, from.offset(-1, -1, -1),
                        from.offset(16, 16, 16), 1));
            }
        }
        copyLeft -= System.nanoTime() - from0;
        return making.section >= making.read.length;
    }

    private static void goOn(Hull hull, long ship, boolean soon) {
        Making making = hull.making;
        if (making.plan == null) {
            if (copy(hull, making)) {
                making.plan = CompletableFuture.supplyAsync(() -> plan(making), worker());
            }
            return;
        }
        if (making.work == null) {
            if (!making.plan.isDone()) {
                return;
            }
            if (making.again == null) {
                making.again = making.plan.join();
                if (making.again == null) {
                    tooBig(hull, ship);
                    return;
                }
                making.again.addAll(hull.owed);
                hull.owed.clear();
                making.again.removeIf(part -> waits(hull, making, part));
                making.read = missing(making);
                making.section = 0;
            }
            if (copy(hull, making)) {
                // A chunk that went while the rest was copied leaves the parts it is in to be made when it comes.
                making.again.removeIf(part -> waits(hull, making, part));
                making.work = CompletableFuture.supplyAsync(() -> build(making), worker());
            }
            return;
        }
        upload(making);
        if (making.work.isDone() && making.made.isEmpty()) {
            int quads = making.work.join();
            int kept = hull.pieces.entrySet().stream().filter(e -> !making.again.contains(e.getKey().longValue()))
                    .mapToInt(e -> e.getValue().quads()).sum();
            if (quads < 0 || quads + kept > MOST_QUADS) {
                tooBig(hull, ship);
                return;
            }
            boolean first = hull.built == 0;
            hull.making = null;
            hull.built = System.nanoTime();
            // All at once, so that she is never seen half old and half new.
            for (long part : making.again) {
                Part old = hull.pieces.remove(part);
                if (old != null) {
                    old.close();
                }
            }
            hull.pieces.putAll(making.up);
            while (quadsOfAll() > MOST_OF_ALL && letOneGo(hull)) {
                // The next one.
            }
            if (first || soon && !making.again.isEmpty()) {
                LOGGER.info("WARP-HULL ship={} {}: {} faces in {} parts of {}, {} of them made now, {} ms", ship,
                        first ? "ready" : "brought up to date", quads + kept, hull.pieces.size(), hull.parts.size(),
                        making.again.size(),
                        (System.nanoTime() - making.began) / 1_000_000);
            }
        }
    }

    /** Sends what a making has made to the graphics card, within the frame's share. */
    private static void upload(Making making) {
        while (true) {
            Piece next = making.made.peek();
            // One full piece, or as many small ones as come to no more than that.
            if (next == null || next.quads() > uploadQuadsLeft) {
                break;
            }
            making.made.poll();
            uploadQuadsLeft -= Math.max(1, next.quads());
            VertexBuffer piece = new VertexBuffer(VertexBuffer.Usage.STATIC);
            try {
                piece.bind();
                piece.upload(next.faces());
            } catch (RuntimeException failure) {
                piece.close();
                throw failure;
            } finally {
                VertexBuffer.unbind();
                SPARE.offer(next.builder());
            }
            Part had = making.up.getOrDefault(next.part(), new Part(new ArrayList<>(), 0));
            had.buffers().add(piece);
            making.up.put(next.part(), new Part(had.buffers(), had.quads() + next.quads()));
        }
    }

    /**
     * Once a frame, after the ships wanted in it: sends on what any hull has made, wanted this frame or not. The three
     * builders are shared, and the one worker waits for one: a ship no longer prepared (she was left, or another is
     * boarded or charges) must not hold them, or no hull is ever made again.
     */
    static void drain() {
        if (failed) {
            return;
        }
        try {
            for (Hull hull : HULLS.values()) {
                if (hull.making != null && hull.making.work != null) {
                    upload(hull.making);
                }
            }
            for (Hull hull : GUESTS.values()) {
                if (hull.making != null && hull.making.work != null) {
                    upload(hull.making);
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    /**
     * Whether a part must wait for chunks; it is owed then. It waits when it has a section read before with blocks in
     * it whose chunk is not here, or went while it was copied: made now, it would be made without them, and the
     * section's own blocks, the same when it comes again, would never make it again.
     */
    private static boolean waits(Hull hull, Making making, long part) {
        for (long at : making.parts.sections(part)) {
            if (touches(making.box, at) && making.parts.holds(at) && (making.absent.contains(at)
                    || !here(hull, at))) {
                hull.owed.add(part);
                return true;
            }
        }
        return false;
    }

    /** What is not copied yet of the parts to make again. */
    private static long[] missing(Making making) {
        LongArrayList all = new LongArrayList();
        for (long part : making.again) {
            for (long at : making.parts.sections(part)) {
                if (touches(making.box, at) && !making.regions.containsKey(at)) {
                    all.add(at);
                }
            }
        }
        return all.toLongArray();
    }

    private static void tooBig(Hull hull, long ship) {
        BlockRegion box = hull.box;
        empty(hull);
        hull.box = box;
        hull.tooBig = true;
        hull.tooBigAt = System.nanoTime();
        LOGGER.info("WARP-HULL ship={} has too many faces to keep; she is lit as she is drawn", ship);
    }

    /** Gives back the pieces that will not be sent to the graphics card, and their builders. */
    private static void letGo(Making making) {
        for (Piece left = making.made.poll(); left != null; left = making.made.poll()) {
            left.faces().release();
            SPARE.offer(left.builder());
        }
    }

    private static int quadsOfAll() {
        return HULLS.values().stream().mapToInt(Hull::quads).sum()
                + GUESTS.values().stream().mapToInt(Hull::quads).sum();
    }

    /** @return whether a ship is being drawn from the engine's own blocks, so that what she came as is not needed */
    private static boolean engineDraws(long ship) {
        Hull hull = HULLS.get(ship);
        return hull != null && !hull.pieces.isEmpty() && System.nanoTime() - hull.used < IDLE_NANOS;
    }

    /**
     * Lets the ship go that was not wanted for longest; before any of them, one of a break-in that is kept twice.
     *
     * @return whether there was one to let go
     */
    private static boolean letOneGo(Hull but) {
        return letOneGo(but, IDLE_NANOS);
    }

    private static boolean letOneGo(Hull but, long after) {
        long now = System.nanoTime();
        for (Map.Entry<Long, Hull> e : GUESTS.entrySet()) {
            if (e.getValue() != but && (now - e.getValue().used > after || engineDraws(e.getKey()))) {
                empty(e.getValue());
                GUESTS.remove(e.getKey());
                return true;
            }
        }
        Map.Entry<Long, Hull> oldest = null;
        for (Map.Entry<Long, Hull> e : HULLS.entrySet()) {
            Hull hull = e.getValue();
            if (hull != but && now - hull.used > after && (oldest == null || hull.used < oldest.getValue().used)) {
                oldest = e;
            }
        }
        if (oldest == null) {
            return false;
        }
        empty(oldest.getValue());
        LET_GO.add(oldest.getKey());
        HULLS.remove(oldest.getKey());
        return true;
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

    /** Off the thread: which parts of her the copied sections change. @return null for a box too big to go through */
    private static LongSet plan(Making making) {
        if (making.dropped || (making.box.max().x() - making.box.min().x() + 3L)
                * (making.box.max().y() - making.box.min().y() + 3L)
                * (making.box.max().z() - making.box.min().z() + 3L) > HullShell.MOST_CELLS) {
            return null;
        }
        List<Copied> read = new ArrayList<>();
        for (long at : making.read) {
            if (making.absent.contains(at)) {
                continue;
            }
            read.add(new Copied(at, making.regions.get(at), SectionPos.of(at).origin(),
                    new BlockPos.MutableBlockPos()));
        }
        return making.parts.take(making.box, read);
    }

    /** A copied section, as {@link HullParts} reads it. */
    private record Copied(long at, BlockAndTintGetter region, BlockPos from, BlockPos.MutableBlockPos cursor)
            implements HullParts.Section {

        private BlockState state(int cell) {
            return region.getBlockState(
                    cursor.set(from.getX() + (cell & 15), from.getY() + (cell >> 8), from.getZ() + (cell >> 4 & 15)));
        }

        @Override
        public int block(int cell) {
            if (region == null) {
                return 0;
            }
            BlockState state = state(cell);
            return state.isAir() ? 0 : Block.getId(state);
        }

        @Override
        public boolean solid(int cell) {
            return region != null && state(cell).isSolidRender(region, cursor);
        }
    }

    /** Off the thread: the faces of the parts to make again. @return how many, -1 for too many */
    private static int build(Making making) {
        BlockRegion box = making.box;
        HullShell shell = making.parts.shell();
        Faces faces = new Faces(making, shell);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        ModelBlockRenderer renderer = Minecraft.getInstance().getBlockRenderer().getModelRenderer();
        RandomSource random = RandomSource.create();
        PoseStack poses = new PoseStack();
        ModelBlockRenderer.enableCaching();
        try {
            for (long part : making.again) {
                faces.part = part;
                for (long section : making.parts.sections(part)) {
                    // Once gone through, a copy is let go of.
                    BlockAndTintGetter copied = making.regions.remove(section);
                    if (copied == null) {
                        continue;
                    }
                    if (making.dropped) {
                        return -1;
                    }
                    BlockPos from = SectionPos.of(section).origin();
                    Unshaded region = new Unshaded(copied);
                    for (int i = 0; i < 4096; i++) {
                        at.set(from.getX() + (i & 15), from.getY() + (i >> 8), from.getZ() + (i >> 4 & 15));
                        int x = at.getX() - box.min().x();
                        int y = at.getY() - box.min().y();
                        int z = at.getZ() - box.min().z();
                        if (!inside(box, at) || !shell.shows(x, y, z)) {
                            continue;
                        }
                        BlockState state = region.getBlockState(at);
                        if (state.getRenderShape() != RenderShape.MODEL
                                || ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent()) {
                            continue;
                        }
                        faces.block(x, y, z, WarpWindows.shines(state));
                        poses.pushPose();
                        poses.translate(at.getX() - making.origin.getX(), at.getY() - making.origin.getY(),
                                at.getZ() - making.origin.getZ());
                        renderer.tesselateBlock(region,
                                Minecraft.getInstance().getBlockRenderer().getBlockModel(state), state, at, poses,
                                faces, true, random, state.getSeed(at), OverlayTexture.NO_OVERLAY);
                        poses.popPose();
                        if (faces.total > MOST_QUADS) {
                            return -1;
                        }
                    }
                }
                faces.finish(part);
            }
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
        /** How much of a face's normal along an axis makes it look that way: a 1-in-3 slope's lesser side and up. */
        private static final float SLANT = 0.3f;
        private final Making making;
        private final HullShell shell;
        private final float[] v = new float[4 * 9];
        private BufferBuilder builder;
        private int corner;
        private int held;
        private int total;
        private int x;
        private int y;
        private int z;
        private boolean lamp;
        private long part;

        private Faces(Making making, HullShell shell) {
            this.making = making;
            this.shell = shell;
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
            if (held >= PIECE_QUADS) {
                finish(part);
            }
            // The quad's own normal is its face's direction (putBulkData): a slope's is one side only.
            float ax = v[18] - v[0];
            float ay = v[19] - v[1];
            float az = v[20] - v[2];
            float bx = v[27] - v[9];
            float by = v[28] - v[10];
            float bz = v[29] - v[11];
            float nx = ay * bz - az * by;
            float ny = az * bx - ax * bz;
            float nz = ax * by - ay * bx;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (!(length > 1e-6f ? showsAny(nx / length, ny / length, nz / length) : showsAny(v[6], v[7], v[8]))) {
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
            held++;
        }

        /** A face on a slope looks two or three ways at once, and is seen from any of them. */
        private boolean showsAny(float nx, float ny, float nz) {
            if (Math.abs(nx) >= SLANT && shell.shows(x, y, z, nx > 0 ? HullShell.EAST : HullShell.WEST)
                    || Math.abs(ny) >= SLANT && shell.shows(x, y, z, ny > 0 ? HullShell.UP : HullShell.DOWN)
                    || Math.abs(nz) >= SLANT && shell.shows(x, y, z, nz > 0 ? HullShell.SOUTH : HullShell.NORTH)) {
                return true;
            }
            // A face whose normal is none of those (none at all, or a model's oddity) goes by the nearest side.
            return Math.abs(nx) < SLANT && Math.abs(ny) < SLANT && Math.abs(nz) < SLANT
                    && shell.shows(x, y, z, side(Direction.getNearest(nx, ny, nz)));
        }

        private static int side(Direction out) {
            return switch (out) {
                case EAST -> HullShell.EAST;
                case WEST -> HullShell.WEST;
                case UP -> HullShell.UP;
                case DOWN -> HullShell.DOWN;
                case SOUTH -> HullShell.SOUTH;
                case NORTH -> HullShell.NORTH;
            };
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

        private void finish(long of) {
            if (builder != null) {
                making.made.add(new Piece(of, held, builder, builder.end()));
                builder = null;
                held = 0;
            }
        }
    }

    /** Her blocks as they stand, with no side of a block shaded for the way it faces: the warp's light does that. */
    private record Unshaded(BlockAndTintGetter region) implements BlockAndTintGetter {
        @Override
        public float getShade(Direction direction, boolean shade) {
            return 1;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return region.getLightEngine();
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos pos) {
            return region.getBrightness(layer, pos);
        }

        @Override
        public int getRawBrightness(BlockPos pos, int less) {
            return region.getRawBrightness(pos, less);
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

    /** The outside blocks sent of a ship, at her own cells: in no level, so nothing is lit and no block has more. */
    private record Sent(BreachHullBlocks blocks, Level level, BlockPos viewer) implements BlockAndTintGetter {
        @Override
        public float getShade(Direction direction, boolean shade) {
            return 1;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return level.getLightEngine();
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos pos) {
            return 15;
        }

        @Override
        public int getRawBrightness(BlockPos pos, int less) {
            return 15 - less;
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return level.getBlockTint(viewer, resolver);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.at(pos.getX(), pos.getY(), pos.getZ());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return blocks.max().y() - blocks.min().y() + 1;
        }

        @Override
        public int getMinBuildHeight() {
            return blocks.min().y();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Keeping

    /** A block changed: the part of a ship it is in is read again, though not at once. */
    static void changed(BlockPos at) {
        for (Hull hull : HULLS.values()) {
            if (hull.box != null && inside(hull.box, at)) {
                hull.dirty.add(SectionPos.asLong(at));
            }
        }
    }

    /** A section is drawn otherwise though no block in it changed (a restyle): its part is made again. */
    static void sectionChanged(long section) {
        for (Hull hull : HULLS.values()) {
            if (hull.box != null && touches(hull.box, section)) {
                hull.dirty.add(section);
                hull.owed.add(hull.parts.part(section));
            }
        }
    }

    /** A chunk came in: what it holds of a ship is read, and made again if it is not what was kept of it. */
    static void came(int chunkX, int chunkZ) {
        for (Hull hull : HULLS.values()) {
            BlockRegion box = hull.box;
            if (box != null && chunkX >= box.min().x() >> 4 && chunkX <= box.max().x() >> 4
                    && chunkZ >= box.min().z() >> 4 && chunkZ <= box.max().z() >> 4) {
                hull.came = System.nanoTime();
                for (int y = box.min().y() >> 4; y <= box.max().y() >> 4; y++) {
                    long at = SectionPos.asLong(chunkX, y, chunkZ);
                    hull.dirty.add(at);
                    hull.later.remove(at);
                    if (hull.making != null) {
                        // A making copies a chunk once, as it is when first touched: what it made of this one may be
                        // of the chunk that was not here, and her blocks, the same when read again, would not say so.
                        hull.owed.add(hull.parts.part(at));
                    }
                }
            }
        }
    }

    /** Once a client tick: what is kept without being seen is held within its room, and ships that are gone let go. */
    static void tick(Level level) {
        long now = System.nanoTime();
        for (Hull hull : HULLS.values()) {
            if (hull.level != null && hull.level != level) {
                // The client is in another level: hers is not held for her. What was made stays; the making that read
                // that level is dropped, and all of her is read again where she is next found (start()).
                dropMaking(hull);
                hull.level = null;
            }
        }
        HULLS.entrySet().removeIf(e -> {
            boolean gone = now - e.getValue().used > GONE_NANOS
                    && !VsClientShipTransforms.isLoaded(level, e.getKey());
            if (gone) {
                empty(e.getValue());
            }
            return gone;
        });
        GUESTS.values().removeIf(guest -> {
            boolean gone = now - guest.used > GUEST_NANOS;
            if (gone) {
                empty(guest);
            }
            return gone;
        });
        while (quadsOfAll() > MOST_KEPT && letOneGo(null, SAFE_NANOS)) {
            // The next one.
        }
        if (target != null && now - drawn > TARGET_NANOS) {
            target.close();
            target = null;
        }
    }

    /** Forgets everything: this client left the server, or the block textures every face points into are new. */
    static void clear() {
        HULLS.values().forEach(WarpHullModel::empty);
        HULLS.clear();
        GUESTS.values().forEach(WarpHullModel::empty);
        GUESTS.clear();
        LET_GO.clear();
        near = List.of();
        if (target != null) {
            target.close();
            target = null;
        }
        failed = false;
    }

    /** Lets go of all that was made of her and all that is being made. */
    private static void empty(Hull hull) {
        hull.pieces.values().forEach(Part::close);
        hull.pieces.clear();
        dropMaking(hull);
        hull.parts = new HullParts(PART);
        hull.origin = null;
        hull.box = null;
        hull.dirty.clear();
        hull.later.clear();
        hull.owed.clear();
        hull.built = 0;
        hull.came = 0;
        hull.tooBig = false;
    }

    /**
     * Drops what is being made of her. Before anything is planned its sections are only read again. A plan has taken
     * them as read already, or will: then all of her is read and made again, and what is drawn of her stays till then.
     */
    private static void dropMaking(Hull hull) {
        Making gone = hull.making;
        if (gone == null) {
            return;
        }
        gone.dropped = true;
        gone.up.values().forEach(Part::close);
        if (gone.work != null) {
            gone.work.whenComplete((faces, failure) -> RenderSystem.recordRenderCall(() -> letGo(gone)));
        }
        hull.making = null;
        if (gone.plan == null) {
            for (long at : gone.read) {
                hull.dirty.add(at);
            }
        } else if (hull.parts == gone.parts) {
            hull.parts = new HullParts(PART);
            hull.owed.addAll(hull.pieces.keySet());
            if (hull.box != null) {
                hull.dirty.addAll(HullParts.beyond(null, hull.box));
            }
            hull.built = 0;
        }
    }

    private static void fail(Throwable failure) {
        LOGGER.error("The warping hull's own model failed; hulls are lit as they are drawn until a reload", failure);
        HULLS.values().forEach(WarpHullModel::empty);
        HULLS.clear();
        GUESTS.values().forEach(WarpHullModel::empty);
        GUESTS.clear();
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
        Optional<Matrix4dc> toWorld = toWorld(level, ship);
        if (failed || toWorld.isEmpty()) {
            return;
        }
        if (hull != null && !hull.pieces.isEmpty()) {
            paint(context, hull, toWorld.get(), light, amount);
            return;
        }
        // One who has just broken in is not made from the engine's blocks yet: what she came as is the same ship.
        Hull guest = GUESTS.get(ship);
        if (guest != null && !guest.pieces.isEmpty()) {
            VsClientShipTransforms.blockExtent(level, ship).flatMap(yard -> WarpGuest.yard(guest.low, guest.high,
                    yard.min(), yard.max())).ifPresent(d -> {
                        guest.used = System.nanoTime();
                        paint(context, guest, new Matrix4d(toWorld.get()).translate(d[0], d[1], d[2]), light, amount);
                    });
        }
    }

    /**
     * Draws a ship of a break-in that the engine does not hold, lit, over the picture, and leaves her in its depth.
     *
     * @param context the frame
     * @param id the ship
     * @param centre her middle, world
     * @param axes her right, up and bow, as long as she is drawn
     * @param light sets the light's own uniforms
     * @return whether she was: false while she is not ready
     */
    static boolean guest(WorldRenderContext context, long id, double[] centre, double[][] axes,
            java.util.function.Consumer<ShaderInstance> light) {
        Hull hull = GUESTS.get(id);
        if (hull == null || hull.pieces.isEmpty() || RenderPass.secondary()) {
            return false;
        }
        hull.used = System.nanoTime();
        return paint(context, hull, WarpGuest.place(centre, axes, hull.low, hull.high), light, 1);
    }

    private static boolean paint(WorldRenderContext context, Hull hull, Matrix4dc toWorld,
            java.util.function.Consumer<ShaderInstance> light, double amount) {
        ShaderInstance shader = WarpShaders.model;
        ShaderInstance lay = WarpShaders.lay;
        if (failed || shader == null || lay == null) {
            return false;
        }
        var main = Minecraft.getInstance().getMainRenderTarget();
        drawn = System.nanoTime();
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
                    .mul(toWorld).translate(hull.origin.getX(), hull.origin.getY(), hull.origin.getZ()));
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
            ready(shader, view, context.projectionMatrix());
            for (Part part : hull.pieces.values()) {
                for (VertexBuffer piece : part.buffers()) {
                    piece.bind();
                    piece.draw();
                }
            }
            shader.clear();
            VertexBuffer.unbind();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.many);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.one);
            GL30.glBlitFramebuffer(0, 0, target.width, target.height, 0, 0, target.width, target.height,
                    GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            main.bindWrite(true);
            lay(context, lay, amount, hull.low != null);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
            return false;
        } finally {
            main.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /** Sets a shader up once for all the pieces of a hull, as {@link VertexBuffer#drawWithShader} does for each. */
    private static void ready(ShaderInstance shader, Matrix4f view, Matrix4f projection) {
        for (int i = 0; i < 12; i++) {
            shader.setSampler("Sampler" + i, RenderSystem.getShaderTexture(i));
        }
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(view);
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(projection);
        }
        shader.apply();
    }

    /**
     * Lays her over the picture, behind whatever stands in front of her.
     *
     * @param deep whether her depth is left in the picture's too: nothing else of her is in it
     */
    private static void lay(WorldRenderContext context, ShaderInstance shader, double amount, boolean deep) {
        Matrix4f projection = context.projectionMatrix();
        shader.setSampler("Hull", target.colour);
        shader.setSampler("HullDepth", target.depth);
        shader.setSampler("Depth", WarpLight.depthCopy());
        shader.safeGetUniform("Reach").set(projection.m22(), projection.m32());
        shader.safeGetUniform("Amount").set((float) Math.min(1, amount));
        if (deep) {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_ALWAYS);
            RenderSystem.depthMask(true);
        } else {
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
        }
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
