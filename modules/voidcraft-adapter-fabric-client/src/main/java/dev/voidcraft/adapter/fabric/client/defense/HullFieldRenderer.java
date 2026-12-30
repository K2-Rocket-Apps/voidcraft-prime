package dev.voidcraft.adapter.fabric.client.defense;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.fabric.defense.DefenseRegistrations;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.hullfield.CloakVisibility;
import dev.voidcraft.client.hullfield.HullFieldClientStore;
import dev.voidcraft.client.hullfield.HullSkin;
import dev.voidcraft.client.hullfield.HullSkinLook;
import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0148's effects, drawn on each ship's own exterior through Valkyrien Skies' frame-interpolated render transform,
 * so every one stays welded to a moving, turning hull.
 *
 * <ul>
 *   <li><b>Polarization</b>: a blue skin that spreads outward from each emitter at the server's spread speed when it is
 *       switched on, then idles as a faint moving shimmer whose strength is each section's charge band; low sections
 *       flicker; switched off, it fades out. A hit flares at its point and ripples outward across her plating.</li>
 *   <li><b>Breach fields</b>: while a field forms, a bright pulse leaves its emitter, runs to the hole's rim, and the
 *       field spreads across the opening cell by cell, each at the delay the server gave it; then the block's own
 *       animated honeycomb holds the hole shut. A hit flashes; a collapse shatters and fades.</li>
 *   <li><b>Camouflage</b> (for a player outside her): a translucent skin coloured from each face's block, washed toward
 *       the sky, with moving distortion bands and brighter edges at grazing angles, in place of her real blocks.</li>
 *   <li><b>Cloak</b>: a bright sweep along her length as the field rises and as it falls, and a brief local ripple when
 *       she is hit; nothing else. Her crew in third person, and crew outside the server allows it, see a faint
 *       outline.</li>
 * </ul>
 *
 * <p><b>Issue #600.</b> Polarization and the moments on the skin are drawn on the GPU: each ship's whole exterior skin
 * is uploaded once a build ({@link HullSkinMesh}), and every frame only uniforms change ({@link HullSkinShader}), so a
 * capital hull costs one draw call rather than a hundred thousand quads transformed, allocated and uploaded each frame.
 * Coverage is the server's own rule (each emitter's reach, its front at the server's spread speed), the skin is every
 * exterior face with no cap, and "exterior" is what the server's shell counts: any block but air is hull, so an open
 * door, a torch or a sign in her plating does not let the outside flood into her rooms. Under a shader pack, or when
 * the program did not load, the same arithmetic ({@link HullSkinLook}) is drawn on the CPU.
 *
 * <p>Skins are built off the render thread from snapshots read a few chunk sections a frame, and rebuilt when her
 * blocks change (no sooner than {@value #CHANGE_REBUILD_TICKS} ticks after the last build, the server shell's own
 * refresh). Nothing is drawn beyond {@value #FAR_METRES} m, and beyond {@value #NEAR_METRES} m only the moments
 * (hits, sweeps), not the idle skin.
 */
public final class HullFieldRenderer {

    /** Beyond this, nothing of a ship's hull fields is drawn. */
    public static final double FAR_METRES = 192.0;
    /** Beyond this, only moments are drawn. */
    public static final double NEAR_METRES = 96.0;
    /** Non-empty chunk sections read into skin snapshots a frame, across every ship. */
    public static final int SNAPSHOT_SECTIONS_PER_FRAME = 24;
    /** Chunk sections looked at (empty or not) a frame, across every ship. */
    public static final int SNAPSHOT_VISITS_PER_FRAME = 2_048;
    /** After her blocks change, the least time from her last build to the next: the server shell's refresh. */
    public static final int CHANGE_REBUILD_TICKS = 40;
    /** A skin is rebuilt this long after its last build even when no change was seen. */
    public static final int REBUILD_TICKS = 1_200;
    /** How fast polarization spreads, in blocks a tick: the server's own rate (HullFieldSystem). */
    public static final double SPREAD_BLOCKS_PER_TICK = HullSkinLook.SPREAD_BLOCKS_PER_TICK;
    /** The most faces the CPU-drawn camouflage, sweep and outline passes draw a frame across every ship. */
    public static final int FACE_BUDGET = 90_000;

    private static final ResourceLocation SKIN = new ResourceLocation("voidcraft", "textures/effect/hull_skin.png");
    private static final ResourceLocation GLOW = new ResourceLocation("voidcraft", "textures/effect/hull_glow.png");
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.defense.renderDiagnostics");
    /** {@code -Dvoidcraft.defense.renderPath=cpu} draws polarization on the CPU even when the program loaded. */
    private static final boolean FORCE_CPU = "cpu".equalsIgnoreCase(System.getProperty("voidcraft.defense.renderPath"));
    private static final ExecutorService BUILDER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-hull-skin");
        thread.setDaemon(true);
        return thread;
    });

    private static final int BLUE = HullSkinLook.BLUE;
    private static final int HOT = 0xD8F2FF;
    private static final double POLARIZATION_LIFT = 0.03;
    private static final double MOMENT_LIFT = 0.05;
    /** The shimmer's clock wraps here, identically on both paths, so a float holds it to a hundredth of a tick. */
    private static final double LOOK_PERIOD = 65_536.0;
    private static final HullSkin.Emitter[] NO_EMITTERS = new HullSkin.Emitter[0];

    private static final Map<Long, ShipSkin> SKINS = new HashMap<>();

    /** A finished build waiting for the render thread: the skin and its vertices. */
    private record Built(HullSkin skin, ByteBuffer vertices) {

        void free() {
            if (vertices != null) {
                MemoryUtil.memFree(vertices);
            }
        }
    }

    /** One ship's skin, its mesh, the snapshot being read for its next build and her polarization's last emitters. */
    private static final class ShipSkin {
        volatile HullSkin skin;
        HullSkinMesh mesh;
        final AtomicReference<Built> built = new AtomicReference<>();
        volatile boolean building;
        volatile boolean closed;
        String builtFor = "";
        long builtTick = Long.MIN_VALUE / 2;
        long usedTick;
        boolean dirty;
        boolean warnedTooLarge;
        boolean warnedWaiting;
        long loggedTick = -1;
        /**
         * How far her snapshot box reaches past the box Valkyrien Skies' client gives her, per side (-x, +x, -y, +y,
         * -z, +z): that box can lag her blocks, and a box short of her slices her open, lets the outside into her
         * rooms through the cut and leaves the far part of her unskinned.
         */
        final int[] grow = new int[6];
        String growFor = "";
        BlockRegion region;
        int cursor;
        boolean[] solid;
        int[] colour;
        boolean[] sealed;
        String snapshotFor;
        // Polarization, as the last state that said she was polarized named it: kept to fade it out.
        HullFieldClientStore.State seen;
        HullSkin.Emitter[] emitters = NO_EMITTERS;
        double[] starts = new double[0];
        boolean[] online = new boolean[0];
        int[] ages = new int[0];
        boolean wasPolarized;
        double offAt = Double.NaN;

        /** Frees everything native this entry holds; render thread. */
        void close() {
            closed = true;
            Built pending = built.getAndSet(null);
            if (pending != null) {
                pending.free();
            }
            if (mesh != null) {
                mesh.close();
                mesh = null;
            }
            skin = null;
        }
    }

    /** One ship's polarization and moments to draw on the GPU this frame. */
    private record GpuDraw(HullSkinMesh mesh, HullSkin skin, Matrix4dc toWorld, HullSkinLook.Polarization polarization,
            List<HullSkinLook.Ripple> ripples) {
    }

    /** Ships whose whole ghost was drawn in the last frame; render thread only. */
    private static final java.util.Set<Long> GHOST_READY = new java.util.HashSet<>();
    /** Snapshot sections left this frame, shared by every ship. */
    private static int snapshotSections;
    private static int snapshotVisits;
    private static long sectionsRead;

    private record Seen(long ship, Matrix4dc transform, BlockRegion box, double distance, CloakVisibility.Mode mode) {
    }

    private HullFieldRenderer() {
    }

    /**
     * Whether a camouflaged ship's ghost stands in for her hull for this player now: her skin is built whole and
     * was drawn last frame. Until it is (her chunks still arriving, her skin building, or the face budget spent),
     * her real hull is drawn instead: camouflage never turns into a cloak.
     *
     * @param engineId the ship
     * @return true while her ghost is drawn
     */
    public static boolean ghostReady(long engineId) {
        return GHOST_READY.contains(engineId);
    }

    /** Issue #1055: ships the environment's effects want a skin for, and the tick each last asked. */
    private static final Map<Long, Long> ENVIRONMENT_DEMAND = new HashMap<>();

    /**
     * Issue #1055: asks for a ship's exterior skin to be read and built, for the environment's heat glow, haze and
     * re-entry sheath, under the same per-frame read budget and the same rebuild rules as the hull fields' own skins.
     * A demand lapses unless repeated.
     *
     * @param engineId the ship
     * @param tick the client tick
     */
    public static void demandSkin(long engineId, long tick) {
        ENVIRONMENT_DEMAND.put(engineId, tick);
    }

    /**
     * Issue #1055: a ship's built exterior skin, immutable, when one has been built.
     *
     * @param engineId the ship
     * @return her skin, empty while none is built
     */
    public static Optional<HullSkin> skinOf(long engineId) {
        ShipSkin entry = SKINS.get(engineId);
        return entry == null ? Optional.empty() : Optional.ofNullable(entry.skin);
    }

    /** Forgets every skin and snapshot, freeing their meshes: on leaving a world, so none outlives it. */
    public static void reset() {
        ENVIRONMENT_DEMAND.clear();
        for (ShipSkin entry : SKINS.values()) {
            entry.close();
        }
        SKINS.clear();
        GHOST_READY.clear();
    }

    /**
     * A block changed on this client: a skin over it is rebuilt (no sooner than {@value #CHANGE_REBUILD_TICKS} ticks
     * after its last build), so damage, repairs and opened or closed doors reach the drawn exterior as they reach the
     * server's shell. Render thread.
     *
     * @param pos the block
     * @param before its state before
     * @param after its state now
     */
    public static void blockChanged(BlockPos pos, BlockState before, BlockState after) {
        if (SKINS.isEmpty() || kind(before) == kind(after)) {
            // A door opening, a light switching, a console turning: still hull, as the server's shell counts it.
            return;
        }
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        for (ShipSkin entry : SKINS.values()) {
            BlockRegion region = entry.region;
            if (region != null && x >= region.min().x() && x <= region.max().x() && y >= region.min().y()
                    && y <= region.max().y() && z >= region.min().z() && z <= region.max().z()) {
                entry.dirty = true;
            }
        }
    }

    /** What a block is to a skin: 0 air, 1 a breach field (shut, not hull), 2 hull. */
    private static int kind(BlockState state) {
        if (state.isAir()) {
            return 0;
        }
        return state.is(DefenseRegistrations.BREACH_FIELD_BLOCK) ? 1 : 2;
    }

    private static void chunkLoaded(int chunkX, int chunkZ) {
        for (ShipSkin entry : SKINS.values()) {
            BlockRegion region = entry.region;
            if (region != null && chunkX >= region.min().x() >> 4 && chunkX <= region.max().x() >> 4
                    && chunkZ >= region.min().z() >> 4 && chunkZ <= region.max().z() >> 4) {
                entry.dirty = true;
            }
        }
    }

    /** Registers the world-render hook, the GPU program and the chunk hook; once, at client start. */
    public static void registerAll() {
        HullSkinShader.register();
        HullFieldProfile.register();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(HullFieldRenderer::render);
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> chunkLoaded(chunk.getPos().x, chunk.getPos().z));
    }

    private static void render(WorldRenderContext context) {
        long started = System.nanoTime();
        ClientLevel level = context.world();
        if (level == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        HullFieldClientStore store = HullFieldClient.store();
        long tick = HullFieldClient.clientTick();
        double now = tick + Math.max(0.0, Math.min(1.0, context.tickDelta()));
        Vec3 camera = context.camera().getPosition();
        Vector3d eye = new Vector3d(camera.x, camera.y, camera.z);
        List<Quad> skin = new ArrayList<>();
        List<Quad> ghost = new ArrayList<>();
        List<Quad> glow = new ArrayList<>();
        List<GpuDraw> gpu = new ArrayList<>();
        Optional<ShaderInstance> program = HullSkinShader.get();
        boolean gpuPath = program.isPresent() && !FORCE_CPU && !SpaceVisualSettings.shaderPackActive();
        int budget = FACE_BUDGET;
        long uploaded = 0;
        long cpuPolarized = 0;
        snapshotSections = SNAPSHOT_SECTIONS_PER_FRAME;
        snapshotVisits = SNAPSHOT_VISITS_PER_FRAME;
        sectionsRead = 0;
        java.util.Set<Long> ships = new java.util.LinkedHashSet<>(store.ships());
        for (HullFieldClientStore.Stealth stealthed : store.stealthed()) {
            ships.add(stealthed.engineId());
        }
        ENVIRONMENT_DEMAND.values().removeIf(asked -> tick - asked > 40);
        ships.addAll(ENVIRONMENT_DEMAND.keySet());
        List<Seen> seen = new ArrayList<>();
        for (long ship : ships) {
            Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, ship);
            Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
            if (transform.isEmpty() || extent.isEmpty()) {
                if (DIAGNOSTICS && tick % 100 == 0) {
                    LOG.info("ADR-0148 ship {}: no render transform ({}) or extent ({}) on this client", ship,
                            transform.isPresent(), extent.isPresent());
                }
                continue;
            }
            BlockRegion box = extent.orElseThrow();
            Vector3d centre = transform.orElseThrow().transformPosition(new Vector3d(
                    (box.min().x() + box.max().x()) / 2.0 + 0.5, (box.min().y() + box.max().y()) / 2.0 + 0.5,
                    (box.min().z() + box.max().z()) / 2.0 + 0.5));
            double distance = Math.max(0.0, centre.distance(eye) - radius(box));
            CloakVisibility.Mode mode = store.mode(ship, tick);
            // A ghost is drawn at any distance her hull would be (camouflage must never read as a cloak); every
            // other effect only within FAR_METRES.
            if (distance > FAR_METRES && mode != CloakVisibility.Mode.GHOST) {
                continue;
            }
            seen.add(new Seen(ship, transform.orElseThrow(), box, distance, mode));
        }
        // Ghosts first, nearest first: they take the face budget before any decoration does, and are drawn whole or
        // not at all.
        seen.sort(java.util.Comparator.comparing((Seen v) -> v.mode() != CloakVisibility.Mode.GHOST)
                .thenComparingDouble(Seen::distance));
        java.util.Set<Long> ghostsDrawn = new java.util.HashSet<>();
        for (Seen view : seen) {
            long ship = view.ship();
            BlockRegion box = view.box();
            double distance = view.distance();
            CloakVisibility.Mode mode = view.mode();
            Optional<HullFieldClientStore.State> state = store.state(ship);
            Optional<HullFieldStateProjection.Detail> detail = state.flatMap(s -> s.projection().detail());
            Optional<HullFieldClientStore.Stealth> stealth = store.stealth(ship);
            boolean aboard = store.aboard(ship);
            boolean near = detail.isPresent() && distance <= NEAR_METRES;
            List<HullFieldClientStore.Effect> moments = new ArrayList<>();
            for (HullFieldClientStore.Effect effect : store.effects()) {
                if (effect.event().engineId() == ship) {
                    moments.add(effect);
                }
            }
            // A ship with hull fields near enough to polarize visibly keeps her skin built before she is switched on,
            // so the spread starts at the emitters the moment the server says so.
            boolean wantsSkin = mode == CloakVisibility.Mode.GHOST || stealth.isPresent() || near || !moments.isEmpty()
                    || ENVIRONMENT_DEMAND.containsKey(ship);
            ShipSkin entry = SKINS.computeIfAbsent(ship, k -> new ShipSkin());
            entry.usedTick = tick;
            if (DIAGNOSTICS && tick % 100 == 0 && tick != entry.loggedTick) {
                entry.loggedTick = tick;
                LOG.info("ADR-0148 ship {}: {} m, mode {}, state {}, detail {}, polarized {}, skin {}, mesh {}, "
                        + "snapshot {}/{}", ship, Math.round(distance), mode, state.isPresent(), detail.isPresent(),
                        state.map(s -> s.projection().polarized()).orElse(false),
                        entry.skin == null ? "none" : entry.skin.size() + " faces", entry.mesh != null,
                        entry.cursor, entry.solid == null ? "-" : "reading");
            }
            uploaded += adopt(entry);
            if (wantsSkin) {
                advanceSnapshot(level, ship, entry, box, detail, tick);
            }
            HullSkin built = entry.skin;
            Draw draw = new Draw(view.transform(), eye, now);
            // Breach field formation and hits: drawn for everyone the server told about them.
            detail.ifPresent(d -> fields(draw, d, state.orElseThrow(), moments, glow, skin));
            if (built == null) {
                continue;
            }
            HullSkinLook.Polarization polarization = null;
            if (mode == CloakVisibility.Mode.GHOST) {
                if (!built.cut() && built.size() <= budget) {
                    budget -= ghost(draw, built, budget, ghost, now);
                    ghostsDrawn.add(ship);
                }
            } else if (mode == CloakVisibility.Mode.NORMAL && near) {
                polarization = polarization(entry, state.orElseThrow(), detail.orElseThrow(), now);
            }
            if (distance > FAR_METRES) {
                continue;
            }
            if (stealth.isPresent()) {
                budget -= sweeps(draw, built, stealth.orElseThrow(), tick, budget, skin);
                boolean outline = CloakVisibility.outlineOf(stealth.orElseThrow().mode(), stealth.orElseThrow().phase(),
                        aboard, HullFieldClient.thirdPerson(), store.outlineAuthorised(ship));
                if (outline && mode != CloakVisibility.Mode.GHOST) {
                    budget -= outline(draw, built, budget, skin);
                }
            }
            List<HullSkinLook.Ripple> ripples = new ArrayList<>();
            for (HullFieldClientStore.Effect effect : moments) {
                moment(draw, effect, mode, ripples, glow);
            }
            if (polarization == null && ripples.isEmpty()) {
                continue;
            }
            if (gpuPath && entry.mesh != null) {
                gpu.add(new GpuDraw(entry.mesh, built, view.transform(), polarization, ripples));
            } else {
                cpuPolarized += cpu(draw, built, polarization, ripples, skin);
            }
        }
        // A camouflaged hull is kept out of the frame only while her whole ghost stands in for it
        // (HullFieldClient's hide rule asks ghostReady). When that changes, the ship renderers rebuild which
        // sections they draw.
        if (!ghostsDrawn.equals(GHOST_READY)) {
            GHOST_READY.clear();
            GHOST_READY.addAll(ghostsDrawn);
            VsShipHide.refresh();
        }
        SKINS.entrySet().removeIf(entry -> {
            if (tick - entry.getValue().usedTick > 600) {
                entry.getValue().close();
                return true;
            }
            return false;
        });
        long gpuFaces = 0;
        long draws = 0;
        if (!skin.isEmpty() || !ghost.isEmpty() || !glow.isEmpty() || !gpu.isEmpty()) {
            PoseStack poses = context.matrixStack();
            poses.pushPose();
            try {
                RenderSystem.enableBlend();
                RenderSystem.disableCull();
                RenderSystem.depthMask(false);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                Matrix4f pose = poses.last().pose();
                // The ghost is a surface, not light: ordinary blending, so she darkens what is behind her a little.
                RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
                RenderSystem.defaultBlendFunc();
                draws += draw(pose, SKIN, ghost);
                for (GpuDraw job : gpu) {
                    long[] counted = drawGpu(program.orElseThrow(), pose, eye, now, job);
                    gpuFaces += counted[0];
                    draws += counted[1];
                }
                // Polarization, fields and sweeps are emitted light: additive, as the shield bubble is.
                RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
                draws += draw(pose, SKIN, skin);
                draws += draw(pose, GLOW, glow);
            } finally {
                RenderSystem.depthMask(true);
                RenderSystem.enableCull();
                RenderSystem.defaultBlendFunc();
                RenderSystem.disableBlend();
                poses.popPose();
            }
        }
        HullFieldProfile.pass(System.nanoTime() - started, gpuFaces, skin.size() + ghost.size() + glow.size(), draws,
                uploaded, sectionsRead);
        if (cpuPolarized > 0 && DIAGNOSTICS && tick % 200 == 0) {
            LOG.info("ADR-0148 polarization drawn on the CPU this frame: {} faces (program {}, shader pack {})",
                    cpuPolarized, program.isPresent() ? "loaded" : "absent", SpaceVisualSettings.shaderPackActive());
        }
    }

    // ------------------------------------------------------------------ skins

    /** Puts a finished build in place of the drawn skin, uploading its mesh; returns the bytes uploaded. */
    private static long adopt(ShipSkin entry) {
        Built next = entry.built.getAndSet(null);
        if (next == null) {
            return 0L;
        }
        if (entry.mesh != null) {
            entry.mesh.close();
            entry.mesh = null;
        }
        long bytes = 0L;
        if (next.vertices() != null) {
            bytes = next.vertices().remaining();
            entry.mesh = HullSkinMesh.upload(next.vertices(), next.skin().size());
        }
        entry.skin = next.skin();
        return bytes;
    }

    private static void advanceSnapshot(ClientLevel level, long ship, ShipSkin entry, BlockRegion box,
            Optional<HullFieldStateProjection.Detail> detail, long tick) {
        // Which emitters she has does not change her skin (the frame's emitters are read from the state), so only
        // her box and her breach fields name a build.
        StringBuilder key = new StringBuilder(box.toString());
        detail.ifPresent(d -> {
            for (HullFieldStateProjection.Field field : d.fields()) {
                key.append('#').append(field.id()).append(':').append(field.nonce()).append(':')
                        .append(field.phase());
            }
        });
        String wanted = key.toString();
        boolean stale = !wanted.equals(entry.builtFor)
                || (entry.dirty && tick - entry.builtTick >= CHANGE_REBUILD_TICKS)
                || tick - entry.builtTick > REBUILD_TICKS;
        // A snapshot under way for this same box is finished whatever the triggers say now: it was wanted when begun.
        boolean underWay = entry.solid != null && wanted.equals(entry.snapshotFor);
        if (entry.building || (!underWay && !stale && (entry.skin != null || entry.built.get() != null))) {
            return;
        }
        if (!wanted.equals(entry.growFor)) {
            java.util.Arrays.fill(entry.grow, 0);
            entry.growFor = wanted;
        }
        int[] grow = entry.grow;
        if (entry.solid == null || !wanted.equals(entry.snapshotFor)) {
            long cells = (long) (box.max().x() - box.min().x() + 3 + grow[0] + grow[1])
                    * (box.max().y() - box.min().y() + 3 + grow[2] + grow[3])
                    * (box.max().z() - box.min().z() + 3 + grow[4] + grow[5]);
            if (cells > HullSkin.MAX_CELLS) {
                if (!entry.warnedTooLarge) {
                    entry.warnedTooLarge = true;
                    LOG.warn("ADR-0148 ship {} spans {} cells, more than a skin is built for ({}): her hull fields are "
                            + "drawn without a skin", ship, cells, HullSkin.MAX_CELLS);
                }
                return;
            }
            entry.region = BlockRegion.between(
                    new BlockCell(box.min().x() - 1 - grow[0], box.min().y() - 1 - grow[2],
                            box.min().z() - 1 - grow[4]),
                    new BlockCell(box.max().x() + 1 + grow[1], box.max().y() + 1 + grow[3],
                            box.max().z() + 1 + grow[5]));
            entry.solid = new boolean[(int) cells];
            entry.colour = new int[(int) cells];
            entry.sealed = new boolean[(int) cells];
            entry.cursor = 0;
            entry.snapshotFor = wanted;
        }
        BlockRegion region = entry.region;
        if (entry.cursor == 0) {
            // Her own columns only: the one-cell pad is air by construction, and the shipyard column it may fall in
            // holds none of her blocks, so the server need never send it.
            if (!chunksLoaded(level, box)) {
                if ((DIAGNOSTICS || HullFieldProfile.ENABLED) && !entry.warnedWaiting) {
                    entry.warnedWaiting = true;
                    LOG.info("ADR-0148 skin for ship {} waits for her chunks to arrive ({})", ship, box);
                }
                // Her blocks are still arriving: a snapshot now would read the missing chunks as air, letting the
                // outside into her rooms until the next build.
                return;
            }
            // A change from here on lands after this snapshot may have read past it: it marks the next build.
            entry.dirty = false;
        }
        int minX = region.min().x();
        int minY = region.min().y();
        int minZ = region.min().z();
        int sizeX = region.max().x() - minX + 1;
        int sizeY = region.max().y() - minY + 1;
        int sx0 = minX >> 4;
        int sy0 = minY >> 4;
        int sz0 = minZ >> 4;
        int nx = (region.max().x() >> 4) - sx0 + 1;
        int ny = (region.max().y() >> 4) - sy0 + 1;
        int nz = (region.max().z() >> 4) - sz0 + 1;
        int total = nx * ny * nz;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (entry.cursor < total && snapshotVisits > 0 && snapshotSections > 0) {
            int c = entry.cursor;
            int sx = sx0 + c % nx;
            int sy = sy0 + (c / nx) % ny;
            int sz = sz0 + c / (nx * ny);
            snapshotVisits--;
            boolean hers = sx >= box.min().x() >> 4 && sx <= box.max().x() >> 4 && sz >= box.min().z() >> 4
                    && sz <= box.max().z() >> 4;
            boolean loaded = level.hasChunk(sx, sz);
            if (!loaded && !hers) {
                // A column only the pad reaches into: air, as the pad is.
                entry.cursor++;
                continue;
            }
            // The same accessor level.getBlockState reads through, so Valkyrien Skies' shipyard chunks resolve here
            // exactly as they do there (its client cache answers hasChunk and Level#getChunk, not a raw lookup).
            LevelChunk chunk = loaded ? level.getChunk(sx, sz) : null;
            if (chunk == null) {
                // A chunk of hers went away mid-read: start again, from fresh arrays, once it is back.
                entry.cursor = 0;
                entry.solid = null;
                entry.colour = null;
                entry.sealed = null;
                return;
            }
            entry.cursor++;
            int sectionIndex = level.getSectionIndexFromSectionY(sy);
            LevelChunkSection[] sections = chunk.getSections();
            if (sectionIndex < 0 || sectionIndex >= sections.length) {
                continue;
            }
            LevelChunkSection section = sections[sectionIndex];
            if (section == null || section.hasOnlyAir()) {
                continue;
            }
            snapshotSections--;
            sectionsRead++;
            int x0 = Math.max(minX, sx << 4);
            int x1 = Math.min(region.max().x(), (sx << 4) + 15);
            int y0 = Math.max(minY, sy << 4);
            int y1 = Math.min(region.max().y(), (sy << 4) + 15);
            int z0 = Math.max(minZ, sz << 4);
            int z1 = Math.min(region.max().z(), (sz << 4) + 15);
            for (int z = z0; z <= z1; z++) {
                for (int y = y0; y <= y1; y++) {
                    int row = sizeX * ((y - minY) + sizeY * (z - minZ)) - minX;
                    for (int x = x0; x <= x1; x++) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        if (state.isAir()) {
                            continue;
                        }
                        int index = row + x;
                        if (state.is(DefenseRegistrations.BREACH_FIELD_BLOCK)) {
                            // Shut, as the server's shell counts it: the room behind a sealed hole is not her outside.
                            entry.sealed[index] = true;
                            continue;
                        }
                        // Hull, as the server's shell counts it: any block but air, whatever its collision shape.
                        entry.solid[index] = true;
                        entry.colour[index] = state.getMapColor(level, pos.set(x, y, z)).col;
                    }
                }
            }
        }
        if (entry.cursor < total) {
            return;
        }
        int sizeZ = region.max().z() - minZ + 1;
        boolean[] cut = HullSkin.padHolds(entry.solid, sizeX, sizeY, sizeZ);
        boolean grown = false;
        for (int side = 0; side < 6; side++) {
            if (cut[side] && grow[side] < MAX_GROW) {
                // Doubling: a box the size of her assembly plate reaches a capital hull in a few reads.
                grow[side] = Math.min(MAX_GROW, Math.max(16, grow[side] * 2));
                grown = true;
            }
        }
        if (grown) {
            // Her blocks reach the pad, which must be open space: the box is short of her. Read again, wider.
            if (DIAGNOSTICS || HullFieldProfile.ENABLED) {
                LOG.info("ADR-0148 skin for ship {}: her blocks reach past her client box {} on sides {}; reading "
                        + "again {} wider", ship, box, java.util.Arrays.toString(cut), java.util.Arrays.toString(grow));
            }
            entry.solid = null;
            entry.colour = null;
            entry.sealed = null;
            entry.cursor = 0;
            return;
        }
        HullSkin.Snapshot snapshot = new HullSkin.Snapshot(minX, minY, minZ, sizeX, sizeY,
                region.max().z() - minZ + 1, entry.solid, entry.colour, entry.sealed);
        entry.solid = null;
        entry.colour = null;
        entry.sealed = null;
        entry.building = true;
        entry.builtFor = wanted;
        entry.builtTick = tick;
        BUILDER.execute(() -> {
            long begun = System.nanoTime();
            try {
                HullSkin skin = HullSkin.build(snapshot, NO_EMITTERS);
                ByteBuffer vertices = HullSkinMesh.vertices(skin);
                Built previous = entry.built.getAndSet(new Built(skin, vertices));
                if (previous != null) {
                    previous.free();
                }
                if (entry.closed) {
                    Built orphan = entry.built.getAndSet(null);
                    if (orphan != null) {
                        orphan.free();
                    }
                }
                if (DIAGNOSTICS || HullFieldProfile.ENABLED) {
                    // Exterior cells, comparable cell for cell with the server's shell (inspect defense: shell=N).
                    java.util.BitSet cells = new java.util.BitSet(snapshot.solid().length);
                    for (int face = 0; face < skin.size(); face++) {
                        cells.set((skin.x(face) - snapshot.minX()) + snapshot.sizeX() * ((skin.y(face)
                                - snapshot.minY()) + snapshot.sizeY() * (skin.z(face) - snapshot.minZ())));
                    }
                    int solid = 0;
                    for (boolean s : snapshot.solid()) {
                        solid += s ? 1 : 0;
                    }
                    if (Boolean.getBoolean("voidcraft.defense.dumpSkin")) {
                        dump(ship, snapshot);
                    }
                    LOG.info("ADR-0148 skin for ship {}: {} exterior faces on {} exterior cells, {} hull blocks, "
                            + "box {} cells {}, in {} ms", ship, skin.size(), cells.cardinality(), solid,
                            snapshot.solid().length, snapshot.minX() + "," + snapshot.minY() + "," + snapshot.minZ()
                            + " size " + snapshot.sizeX() + "x" + snapshot.sizeY() + "x" + snapshot.sizeZ(),
                            (System.nanoTime() - begun) / 1_000_000);
                }
            } catch (RuntimeException | OutOfMemoryError failure) {
                LOG.warn("ADR-0148 skin for ship {} could not be built: {}", ship, failure.toString());
            } finally {
                entry.building = false;
            }
        });
    }

    /**
     * The most a snapshot box is grown past her client box on one side, in blocks: past any hull this mod fits;
     * {@link HullSkin#MAX_CELLS} bounds the box as a whole.
     */
    private static final int MAX_GROW = 512;

    /** Dev only ({@code -Dvoidcraft.defense.dumpSkin=true}): a snapshot's box and hull bits, for offline comparison. */
    private static void dump(long ship, HullSkin.Snapshot snapshot) {
        java.nio.file.Path path = java.nio.file.Path.of("voidcraft", "hull-skin-" + ship + ".txt");
        try {
            java.nio.file.Files.createDirectories(path.getParent());
            StringBuilder out = new StringBuilder();
            out.append(snapshot.minX()).append(' ').append(snapshot.minY()).append(' ').append(snapshot.minZ())
                    .append(' ').append(snapshot.sizeX()).append(' ').append(snapshot.sizeY()).append(' ')
                    .append(snapshot.sizeZ()).append('\n');
            boolean[] solid = snapshot.solid();
            for (int i = 0; i < solid.length; i++) {
                out.append(solid[i] ? '1' : (snapshot.sealed()[i] ? '2' : '0'));
            }
            java.nio.file.Files.writeString(path, out);
        } catch (java.io.IOException failure) {
            LOG.warn("could not dump the skin snapshot: {}", failure.toString());
        }
    }

    private static boolean chunksLoaded(ClientLevel level, BlockRegion region) {
        for (int cx = region.min().x() >> 4; cx <= region.max().x() >> 4; cx++) {
            for (int cz = region.min().z() >> 4; cz <= region.max().z() >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static double radius(BlockRegion box) {
        double dx = box.max().x() - box.min().x();
        double dy = box.max().y() - box.min().y();
        double dz = box.max().z() - box.min().z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz) / 2.0;
    }

    // ------------------------------------------------------------------ polarization

    /**
     * This frame's polarization of one ship, from her latest state; while she is being switched off, from the last
     * state that said she was polarized, fading over {@link HullSkinLook#COLLAPSE_TICKS}.
     *
     * @return the frame, null when nothing of it is drawn
     */
    private static HullSkinLook.Polarization polarization(ShipSkin entry, HullFieldClientStore.State state,
            HullFieldStateProjection.Detail detail, double now) {
        double fade;
        if (state.projection().polarized()) {
            if (entry.seen != state) {
                entry.seen = state;
                List<HullFieldStateProjection.Emitter> list = detail.emitters();
                int count = Math.min(list.size(), HullSkinShader.MAX_EMITTERS);
                entry.emitters = new HullSkin.Emitter[count];
                entry.starts = new double[count];
                entry.online = new boolean[count];
                entry.ages = new int[count];
                for (int e = 0; e < count; e++) {
                    HullFieldStateProjection.Emitter emitter = list.get(e);
                    entry.emitters[e] = new HullSkin.Emitter(emitter.cell().x(), emitter.cell().y(),
                            emitter.cell().z(), emitter.radius());
                    entry.starts[e] = state.startOf(emitter.activationAge());
                    entry.online[e] = emitter.online();
                    entry.ages[e] = emitter.activationAge();
                }
            }
            entry.wasPolarized = true;
            entry.offAt = Double.NaN;
            fade = 1.0;
        } else if (entry.wasPolarized) {
            if (Double.isNaN(entry.offAt)) {
                entry.offAt = now;
            }
            fade = HullSkinLook.collapse(now - entry.offAt);
            if (fade <= 0.0) {
                entry.wasPolarized = false;
                return null;
            }
        } else {
            return null;
        }
        double[] fronts = new double[entry.emitters.length];
        boolean any = false;
        for (int e = 0; e < fronts.length; e++) {
            fronts[e] = HullSkinLook.front(now, entry.starts[e], entry.online[e], entry.ages[e]);
            any |= fronts[e] >= 0;
        }
        if (!any) {
            return null;
        }
        double[] base = new double[HullSkin.DIRECTIONS.length];
        boolean[] flicker = new boolean[HullSkin.DIRECTIONS.length];
        for (int d = 0; d < base.length; d++) {
            HullFieldStateProjection.Section section = detail.sections().get(HullSkinLook.regionOf(d));
            base[d] = HullSkinLook.base(section);
            flicker[d] = HullSkinLook.flickers(section);
        }
        return new HullSkinLook.Polarization(now % LOOK_PERIOD, entry.emitters, fronts, base, flicker, fade);
    }

    /** Draws one ship's polarization and moments on the CPU; returns the faces it wrote. */
    private static long cpu(Draw draw, HullSkin skin, HullSkinLook.Polarization polarization,
            List<HullSkinLook.Ripple> ripples, List<Quad> out) {
        long drawn = 0;
        for (int face = 0; face < skin.size(); face++) {
            if (polarization != null) {
                double alpha = HullSkinLook.polarization(skin, face, polarization);
                if (alpha > 0) {
                    out.add(draw.face(skin, face, POLARIZATION_LIFT, BLUE, alpha, draw.now * 0.01));
                    drawn++;
                }
            }
            for (HullSkinLook.Ripple ripple : ripples) {
                double alpha = HullSkinLook.ripple(ripple, skin, face);
                if (alpha > 0) {
                    out.add(draw.face(skin, face, MOMENT_LIFT, ripple.rgb(), alpha, draw.now * 0.03));
                    drawn++;
                }
            }
        }
        return drawn;
    }

    /** Draws one ship's polarization and moments with the program; returns {faces, draw calls}. */
    private static long[] drawGpu(ShaderInstance shader, Matrix4f pose, Vector3d eye, double now, GpuDraw job) {
        HullSkin skin = job.skin();
        int ox = skin.originX();
        int oy = skin.originY();
        int oz = skin.originZ();
        // Camera-relative in double first: the shipyard puts her millions of blocks out, past what a float holds.
        Matrix4d model = new Matrix4d().translation(-eye.x, -eye.y, -eye.z).mul(job.toWorld()).translate(ox, oy, oz);
        Matrix4f modelView = new Matrix4f(pose).mul(new Matrix4f(model));
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(modelView);
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(RenderSystem.getProjectionMatrix());
        }
        HullSkinLook.Polarization polarization = job.polarization();
        shader.safeGetUniform("Now").set((float) (polarization != null ? polarization.now() : now % LOOK_PERIOD));
        shader.safeGetUniform("Lift").set((float) POLARIZATION_LIFT);
        shader.safeGetUniform("Fade").set(polarization == null ? 0.0f : (float) polarization.fade());
        RenderSystem.setShaderTexture(0, SKIN);
        shader.setSampler("Sampler0", RenderSystem.getShaderTexture(0));
        List<HullSkinLook.Ripple> ripples = job.ripples();
        int batches = Math.max(polarization != null ? 1 : 0,
                (ripples.size() + HullSkinShader.MAX_RIPPLES - 1) / HullSkinShader.MAX_RIPPLES);
        long draws = 0;
        try {
            shader.apply();
            HullSkinShader.Locations at = HullSkinShader.locations(shader);
            if (polarization != null) {
                HullSkin.Emitter[] emitters = polarization.emitters();
                float[] cells = new float[emitters.length * 4];
                float[] fronts = new float[HullSkinShader.MAX_EMITTERS];
                for (int e = 0; e < emitters.length; e++) {
                    cells[e * 4] = emitters[e].x() - ox;
                    cells[e * 4 + 1] = emitters[e].y() - oy;
                    cells[e * 4 + 2] = emitters[e].z() - oz;
                    cells[e * 4 + 3] = emitters[e].radius() == HullSkin.UNLIMITED ? -1.0f : emitters[e].radius();
                    fronts[e] = (float) polarization.fronts()[e];
                }
                HullSkinShader.setInt(at.emitterCount(), emitters.length);
                HullSkinShader.setVec4(at.emitters(), cells, emitters.length);
                HullSkinShader.setVec4(at.fronts(), fronts, (emitters.length + 3) / 4);
                float[] base = new float[HullSkin.DIRECTIONS.length];
                float[] flicker = new float[HullSkin.DIRECTIONS.length];
                for (int d = 0; d < base.length; d++) {
                    base[d] = (float) polarization.base()[d];
                    flicker[d] = polarization.flicker()[d] ? 1.0f : 0.0f;
                }
                HullSkinShader.setFloats(at.dirBase(), base);
                HullSkinShader.setFloats(at.dirFlicker(), flicker);
            } else {
                HullSkinShader.setInt(at.emitterCount(), 0);
            }
            for (int batch = 0; batch < batches; batch++) {
                if (batch == 1) {
                    // Every further batch adds only its ripples: the polarization is already in the frame.
                    shader.safeGetUniform("Fade").set(0.0f);
                    shader.apply();
                }
                int from = batch * HullSkinShader.MAX_RIPPLES;
                int count = Math.max(0, Math.min(HullSkinShader.MAX_RIPPLES, ripples.size() - from));
                float[] a = new float[count * 4];
                float[] b = new float[count * 4];
                float[] c = new float[count * 4];
                for (int r = 0; r < count; r++) {
                    HullSkinLook.Ripple ripple = ripples.get(from + r);
                    a[r * 4] = (float) (ripple.x() - ox);
                    a[r * 4 + 1] = (float) (ripple.y() - oy);
                    a[r * 4 + 2] = (float) (ripple.z() - oz);
                    a[r * 4 + 3] = (float) ripple.reach();
                    b[r * 4] = ((ripple.rgb() >> 16) & 0xFF) / 255.0f;
                    b[r * 4 + 1] = ((ripple.rgb() >> 8) & 0xFF) / 255.0f;
                    b[r * 4 + 2] = (ripple.rgb() & 0xFF) / 255.0f;
                    b[r * 4 + 3] = (float) ripple.strength();
                    c[r * 4] = ripple.ring() ? 1.0f : 0.0f;
                    c[r * 4 + 1] = (float) ripple.fade();
                }
                HullSkinShader.setInt(at.rippleCount(), count);
                HullSkinShader.setVec4(at.rippleA(), a, count);
                HullSkinShader.setVec4(at.rippleB(), b, count);
                HullSkinShader.setVec4(at.rippleC(), c, count);
                job.mesh().draw();
                draws++;
            }
        } finally {
            shader.clear();
        }
        return new long[] {(long) job.mesh().faces() * draws, draws};
    }

    // ------------------------------------------------------------------ passes

    private static int ghost(Draw draw, HullSkin skin, int budget, List<Quad> out, double now) {
        int sky = skyColour();
        int drawn = 0;
        for (int face = 0; face < skin.size() && drawn < budget; face++) {
            int colour = mix(skin.colour(face), sky, 0.6);
            double band = ((skin.y(face) + now * 0.15) % 7 + 7) % 7 < 1.2 ? 0.12 : 0.0;
            double ripple = 0.06 * Math.sin(now * 0.2 + skin.x(face) * 0.5 + skin.z(face) * 0.3);
            double alpha = 0.30 + band + ripple + 0.18 * draw.grazing(skin, face);
            out.add(draw.face(skin, face, 0.01, colour, Math.max(0.12, Math.min(0.62, alpha)), now * 0.004));
            drawn++;
        }
        return drawn;
    }

    private static int sweeps(Draw draw, HullSkin skin, HullFieldClientStore.Stealth stealth, long tick, int budget,
            List<Quad> out) {
        int progress = CloakVisibility.progress(stealth.phaseAge(tick), stealth.phaseTicks());
        double position;
        if (stealth.phase() == StealthPhase.ENGAGING) {
            position = progress / 1000.0 / (CloakVisibility.DROP_AT_PERMILLE / 1000.0);
        } else if (stealth.phase() == StealthPhase.DISENGAGING) {
            position = 1.0 - progress / 1000.0 / (CloakVisibility.RETURN_AT_PERMILLE / 1000.0);
        } else {
            return 0;
        }
        if (position < 0.0 || position > 1.05 || skin.size() == 0) {
            return 0;
        }
        int minZ = skin.faceMinZ();
        int maxZ = skin.faceMaxZ();
        double plane = maxZ - position * (maxZ - minZ);
        int colour = stealth.mode() == StealthMode.CLOAK ? HOT : HullSkinLook.VIOLET;
        int drawn = 0;
        for (int face = 0; face < skin.size() && drawn < budget; face++) {
            double d = Math.abs(skin.z(face) - plane);
            if (d > 4.0) {
                continue;
            }
            out.add(draw.face(skin, face, 0.04, colour, 0.85 * (1.0 - d / 4.0), draw.now * 0.02));
            drawn++;
        }
        return drawn;
    }

    private static int outline(Draw draw, HullSkin skin, int budget, List<Quad> out) {
        int drawn = 0;
        for (int face = 0; face < skin.size() && drawn < budget; face += 1) {
            out.add(draw.face(skin, face, 0.05, BLUE, 0.05, 0.0));
            drawn++;
        }
        return drawn;
    }

    /** One moment: its flare, and the ripple it leaves on the skin. */
    private static void moment(Draw draw, HullFieldClientStore.Effect effect, CloakVisibility.Mode mode,
            List<HullSkinLook.Ripple> ripples, List<Quad> glowOut) {
        HullFieldEventProjection event = effect.event();
        double age = draw.now - effect.startTick();
        if (mode == CloakVisibility.Mode.HIDDEN && event.kind() != HullFieldEventProjection.Kind.CLOAKED_HIT) {
            return;
        }
        double px = event.point().x();
        double py = event.point().y();
        double pz = event.point().z();
        Optional<HullSkinLook.Ripple> ripple = HullSkinLook.ripple(event.kind(), new double[] {px, py, pz}, age,
                draw.now);
        if (ripple.isEmpty()) {
            return;
        }
        if (event.kind() == HullFieldEventProjection.Kind.POLARIZED_IMPACT) {
            glowOut.add(draw.flare(px, py, pz, 2.6 * (1.0 - age / 14.0), HOT, Math.max(0.0, 1.0 - age / 12.0)));
        } else if (event.kind() == HullFieldEventProjection.Kind.EMITTER_FAILURE) {
            glowOut.add(draw.flare(px, py, pz, 0.8, HullSkinLook.AMBER, 0.8 * (1.0 - age / 30.0)));
        }
        ripples.add(ripple.orElseThrow());
    }

    private static void fields(Draw draw, HullFieldStateProjection.Detail detail, HullFieldClientStore.State state,
            List<HullFieldClientStore.Effect> moments, List<Quad> glow, List<Quad> skin) {
        for (HullFieldStateProjection.Field field : detail.fields()) {
            double start = state.startOf(field.formAge());
            double age = draw.now - start;
            if (field.phase() == BreachFieldPhase.FORMING || age < field.formTicks()) {
                // The projection: a pulse from the emitter to the rim along her surface, then the spread.
                double projection = Math.max(1, field.projectionTicks());
                if (age >= 0 && age < projection) {
                    double t = age / projection;
                    BlockCell from = field.emitter();
                    BlockCell to = field.arrival();
                    double x = from.x() + 0.5 + (to.x() - from.x()) * t;
                    double y = from.y() + 0.5 + (to.y() - from.y()) * t;
                    double z = from.z() + 0.5 + (to.z() - from.z()) * t;
                    glow.add(draw.flare(x, y, z, 0.9, HOT, 0.95));
                    for (int trail = 1; trail <= 4; trail++) {
                        double back = Math.max(0.0, t - trail * 0.05);
                        glow.add(draw.flare(from.x() + 0.5 + (to.x() - from.x()) * back,
                                from.y() + 0.5 + (to.y() - from.y()) * back,
                                from.z() + 0.5 + (to.z() - from.z()) * back, 0.7 - trail * 0.1, BLUE,
                                0.5 - trail * 0.1));
                    }
                    if (age < 4) {
                        glow.add(draw.flare(from.x() + 0.5, from.y() + 0.5, from.z() + 0.5, 1.6, HOT,
                                1.0 - age / 4.0));
                    }
                }
                double spread = age - projection;
                for (Map.Entry<BlockCell, Integer> cell : field.cells().entrySet()) {
                    double lit = spread - cell.getValue();
                    if (lit < 0) {
                        continue;
                    }
                    double alpha = Math.min(0.75, 0.25 + lit * 0.12);
                    BlockCell c = cell.getKey();
                    for (int d = 0; d < 6; d++) {
                        skin.add(draw.cubeFace(c.x(), c.y(), c.z(), d, 0.02, lit < 2 ? HOT : BLUE, alpha,
                                draw.now * 0.02));
                    }
                }
                if (spread >= 0 && spread < 3) {
                    BlockCell rim = field.arrival();
                    glow.add(draw.flare(rim.x() + 0.5, rim.y() + 0.5, rim.z() + 0.5, 1.2, HOT, 1.0 - spread / 3.0));
                }
            }
        }
        for (HullFieldClientStore.Effect effect : moments) {
            HullFieldEventProjection event = effect.event();
            double age = draw.now - effect.startTick();
            if (event.kind() == HullFieldEventProjection.Kind.FIELD_HIT && age < 12) {
                glow.add(draw.flare(event.point().x(), event.point().y(), event.point().z(), 1.5, HOT,
                        1.0 - age / 12.0));
            }
            if (event.kind() == HullFieldEventProjection.Kind.FIELD_COLLAPSE && age < 16) {
                glow.add(draw.flare(event.point().x(), event.point().y(), event.point().z(), 2.5 + age * 0.1,
                        HullSkinLook.AMBER, 0.8 * (1.0 - age / 16.0)));
            }
            if (event.kind() == HullFieldEventProjection.Kind.CELL_REPAIRED && age < 10) {
                glow.add(draw.flare(event.point().x(), event.point().y(), event.point().z(), 0.8, BLUE,
                        0.6 * (1.0 - age / 10.0)));
            }
        }
    }

    // ------------------------------------------------------------------ geometry

    /** One quad, already relative to the camera. */
    private record Quad(float[] xyz, float u0, float v0, int argb) {
    }

    /** What every CPU pass needs to place a quad in the camera's frame. */
    private static final class Draw {
        final Matrix4dc toWorld;
        final Vector3d eye;
        final double now;
        final Vector3d scratch = new Vector3d();
        final Vector3d normalScratch = new Vector3d();

        Draw(Matrix4dc toWorld, Vector3d eye, double now) {
            this.toWorld = toWorld;
            this.eye = eye;
            this.now = now;
        }

        Quad face(HullSkin skin, int face, double lift, int rgb, double alpha, double scroll) {
            return cubeFace(skin.x(face), skin.y(face), skin.z(face), skin.direction(face), lift, rgb, alpha, scroll);
        }

        Quad cubeFace(int x, int y, int z, int direction, double lift, int rgb, double alpha, double scroll) {
            int[] n = HullSkin.DIRECTIONS[direction];
            double[][] corners = CORNERS[direction];
            float[] xyz = new float[12];
            for (int i = 0; i < 4; i++) {
                double[] c = corners[i];
                toWorld.transformPosition(scratch.set(x + c[0] + n[0] * lift, y + c[1] + n[1] * lift,
                        z + c[2] + n[2] * lift));
                xyz[i * 3] = (float) (scratch.x - eye.x);
                xyz[i * 3 + 1] = (float) (scratch.y - eye.y);
                xyz[i * 3 + 2] = (float) (scratch.z - eye.z);
            }
            // One whole tile a block face: textures are clamped, so the lattice is laid down once per face.
            return new Quad(xyz, 0f, 0f, argb(alpha, rgb));
        }

        Quad flare(double x, double y, double z, double size, int rgb, double alpha) {
            toWorld.transformPosition(scratch.set(x, y, z));
            double cx = scratch.x - eye.x;
            double cy = scratch.y - eye.y;
            double cz = scratch.z - eye.z;
            // A camera-facing square: two axes perpendicular to the line of sight.
            Vector3d look = new Vector3d(cx, cy, cz);
            if (look.lengthSquared() < 1e-6) {
                look.set(0, 0, 1);
            }
            look.normalize();
            Vector3d right = new Vector3d(look).cross(0, 1, 0);
            if (right.lengthSquared() < 1e-6) {
                right.set(1, 0, 0);
            }
            right.normalize().mul(size);
            Vector3d up = new Vector3d(right).cross(look).normalize().mul(size);
            float[] xyz = {
                (float) (cx - right.x - up.x), (float) (cy - right.y - up.y), (float) (cz - right.z - up.z),
                (float) (cx + right.x - up.x), (float) (cy + right.y - up.y), (float) (cz + right.z - up.z),
                (float) (cx + right.x + up.x), (float) (cy + right.y + up.y), (float) (cz + right.z + up.z),
                (float) (cx - right.x + up.x), (float) (cy - right.y + up.y), (float) (cz - right.z + up.z),
            };
            return new Quad(xyz, -1f, -1f, argb(alpha, rgb));
        }

        /** 0 facing the camera, 1 seen edge-on. */
        double grazing(HullSkin skin, int face) {
            int[] n = HullSkin.DIRECTIONS[skin.direction(face)];
            Vector3d centre = toWorld.transformPosition(scratch.set(skin.x(face) + 0.5, skin.y(face) + 0.5,
                    skin.z(face) + 0.5));
            double ex = eye.x - centre.x;
            double ey = eye.y - centre.y;
            double ez = eye.z - centre.z;
            Vector3d normal = toWorld.transformDirection(normalScratch.set(n[0], n[1], n[2])).normalize();
            double length = Math.sqrt(ex * ex + ey * ey + ez * ez);
            if (length < 1e-9) {
                return 0.0;
            }
            return 1.0 - Math.abs((normal.x * ex + normal.y * ey + normal.z * ez) / length);
        }
    }

    /** Each face direction's four corners, computed once rather than for every face of every frame. */
    private static final double[][][] CORNERS = new double[HullSkin.DIRECTIONS.length][][];

    static {
        for (int direction = 0; direction < HullSkin.DIRECTIONS.length; direction++) {
            CORNERS[direction] = corners(HullSkin.DIRECTIONS[direction]);
        }
    }

    private static double[][] corners(int[] n) {
        if (n[0] != 0) {
            double x = n[0] > 0 ? 1 : 0;
            return new double[][] {{x, 0, 0}, {x, 1, 0}, {x, 1, 1}, {x, 0, 1}};
        }
        if (n[1] != 0) {
            double y = n[1] > 0 ? 1 : 0;
            return new double[][] {{0, y, 0}, {1, y, 0}, {1, y, 1}, {0, y, 1}};
        }
        double z = n[2] > 0 ? 1 : 0;
        return new double[][] {{0, 0, z}, {1, 0, z}, {1, 1, z}, {0, 1, z}};
    }

    private static int skyColour() {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.level == null || minecraft.gameRenderer == null) {
            return 0x101820;
        }
        Vec3 sky = minecraft.level.getSkyColor(minecraft.gameRenderer.getMainCamera().getPosition(), 1.0f);
        return ((int) (sky.x * 255) << 16) | ((int) (sky.y * 255) << 8) | (int) (sky.z * 255);
    }

    private static int mix(int a, int b, double t) {
        int r = (int) (((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) (((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) ((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static int argb(double alpha, int rgb) {
        int a = (int) Math.max(0, Math.min(255, Math.round(alpha * 255)));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static int draw(Matrix4f pose, ResourceLocation texture, List<Quad> quads) {
        if (quads.isEmpty()) {
            return 0;
        }
        RenderSystem.setShaderTexture(0, texture);
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        try {
            for (Quad quad : quads) {
                float r = ((quad.argb() >> 16) & 0xFF) / 255.0f;
                float g = ((quad.argb() >> 8) & 0xFF) / 255.0f;
                float b = (quad.argb() & 0xFF) / 255.0f;
                float a = ((quad.argb() >>> 24) & 0xFF) / 255.0f;
                for (int i = 0; i < 4; i++) {
                    float u = i == 1 || i == 2 ? 1f : 0f;
                    float v = i >= 2 ? 1f : 0f;
                    buffer.vertex(pose, quad.xyz()[i * 3], quad.xyz()[i * 3 + 1], quad.xyz()[i * 3 + 2]).uv(u, v)
                            .color(r, g, b, a).endVertex();
                }
            }
        } finally {
            tesselator.end();
        }
        return 1;
    }
}
