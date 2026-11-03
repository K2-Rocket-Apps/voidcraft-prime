package dev.voidcraft.adapter.fabric.client.defense;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.defense.DefenseRegistrations;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.hullfield.CloakVisibility;
import dev.voidcraft.client.hullfield.HullFieldClientStore;
import dev.voidcraft.client.hullfield.HullSkin;
import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0148's effects, drawn on each ship's own exterior through Valkyrien Skies' frame-interpolated render transform,
 * so every one stays welded to a moving, turning hull.
 *
 * <ul>
 *   <li><b>Polarization</b>: a blue skin that spreads outward from each emitter along her surface at the server's
 *       spread speed when it is switched on, then idles as a faint moving shimmer whose strength is each section's
 *       charge band; low sections flicker. A hit flares at its point and ripples outward across her plating.</li>
 *   <li><b>Breach fields</b>: a force field, never a block (the field block has no model). While a field forms, a
 *       bright pulse leaves its emitter, runs along her surface to the hole's rim, and the field spreads across the
 *       seal that holds the air in, then over the rest of the hole, cell by cell, each at the delay the server gave
 *       it. Once up it is a thin shimmering membrane over the hole's open faces, flickering amber when unstable. A
 *       hit flashes; a collapse shatters and fades.</li>
 *   <li><b>Camouflage</b> (for a player outside her): a translucent skin coloured from each face's block, washed toward
 *       the sky, with moving distortion bands and brighter edges at grazing angles, in place of her real blocks.</li>
 *   <li><b>Cloak</b>: a bright sweep along her length as the field rises and as it falls, and a brief local ripple when
 *       she is hit; nothing else. Her crew in third person, and crew outside the server allows it, see a faint
 *       outline.</li>
 * </ul>
 *
 * <p>Skins are built off the render thread from block snapshots copied a slice a frame; nothing is drawn beyond
 * {@value #FAR_METRES} m, and beyond {@value #NEAR_METRES} m only the moments (hits, sweeps), not the idle skin.
 */
public final class HullFieldRenderer {

    /** Beyond this, nothing of a ship's hull fields is drawn. */
    public static final double FAR_METRES = 192.0;
    /** Beyond this, only moments are drawn. */
    public static final double NEAR_METRES = 96.0;
    /** Blocks read into a skin snapshot a frame. */
    public static final int SNAPSHOT_CELLS_PER_FRAME = 48_000;
    /** How often a skin is rebuilt while it is used, in client ticks. */
    public static final int REBUILD_TICKS = 300;
    /** How fast polarization spreads, in blocks a tick: the server's own rate (HullFieldSystem). */
    public static final double SPREAD_BLOCKS_PER_TICK = 0.6;
    /** The most faces drawn a frame across every ship. */
    public static final int FACE_BUDGET = 90_000;

    private static final ResourceLocation SKIN = new ResourceLocation("voidcraft", "textures/effect/hull_skin.png");
    private static final ResourceLocation GLOW = new ResourceLocation("voidcraft", "textures/effect/hull_glow.png");
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.defense.renderDiagnostics");
    private static final ExecutorService BUILDER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-hull-skin");
        thread.setDaemon(true);
        return thread;
    });

    private static final int BLUE = 0x4FB8FF;
    private static final int HOT = 0xD8F2FF;
    /** A standing breach field's membrane. */
    private static final int FIELD = 0x6FC8FF;

    private static final Map<Long, ShipSkin> SKINS = new HashMap<>();

    /** One ship's skin and the snapshot being copied for its next build. */
    private static final class ShipSkin {
        volatile HullSkin skin;
        volatile boolean building;
        String builtFor = "";
        long builtTick = Long.MIN_VALUE / 2;
        long usedTick;
        BlockRegion region;
        int cursor;
        boolean[] solid;
        int[] colour;
        boolean[] sealed;
        List<int[]> emitters;
        String snapshotFor;
    }

    /** Ships whose whole ghost was drawn in the last frame; render thread only. */
    private static final java.util.Set<Long> GHOST_READY = new java.util.HashSet<>();
    /** Snapshot cells left this frame, shared by every ship. */
    private static int snapshotBudget;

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

    /** Forgets every skin and snapshot: on leaving a world, so none outlives it. */
    public static void reset() {
        SKINS.clear();
        GHOST_READY.clear();
    }

    /** Registers the world-render hook; once, at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(HullFieldRenderer::render);
    }

    private static void render(WorldRenderContext context) {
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
        int budget = FACE_BUDGET;
        snapshotBudget = SNAPSHOT_CELLS_PER_FRAME;
        java.util.Set<Long> ships = new java.util.LinkedHashSet<>(store.ships());
        for (HullFieldClientStore.Stealth stealthed : store.stealthed()) {
            ships.add(stealthed.engineId());
        }
        List<Seen> seen = new ArrayList<>();
        for (long ship : ships) {
            Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, ship);
            Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
            if (transform.isEmpty() || extent.isEmpty()) {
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
            boolean polarizedNear = detail.isPresent() && state.orElseThrow().projection().polarized()
                    && distance <= NEAR_METRES;
            boolean wantsSkin = mode == CloakVisibility.Mode.GHOST || stealth.isPresent() || polarizedNear
                    || store.effects().stream().anyMatch(e -> e.event().engineId() == ship);
            ShipSkin entry = SKINS.computeIfAbsent(ship, k -> new ShipSkin());
            entry.usedTick = tick;
            if (wantsSkin) {
                advanceSnapshot(level, ship, entry, box, detail, tick);
            }
            HullSkin built = entry.skin;
            Draw draw = new Draw(view.transform(), eye, now);
            // Breach fields, forming and standing, and their hits: drawn for everyone the server told about them.
            if (mode != CloakVisibility.Mode.HIDDEN) {
                detail.ifPresent(d -> fields(level, draw, d, state.orElseThrow(), glow, skin));
            }
            if (built == null) {
                continue;
            }
            if (mode == CloakVisibility.Mode.GHOST) {
                if (!built.cut() && built.size() <= budget) {
                    budget -= ghost(draw, built, budget, ghost, now);
                    ghostsDrawn.add(ship);
                }
            } else if (mode == CloakVisibility.Mode.NORMAL && polarizedNear) {
                budget -= polarization(draw, built, detail.orElseThrow(), state.orElseThrow(), budget, skin);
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
            for (HullFieldClientStore.Effect effect : store.effects()) {
                if (effect.event().engineId() == ship) {
                    budget -= moment(draw, built, effect, mode, budget, skin, glow);
                }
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
        SKINS.entrySet().removeIf(entry -> tick - entry.getValue().usedTick > 600);
        if (skin.isEmpty() && ghost.isEmpty() && glow.isEmpty()) {
            return;
        }
        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            // The ghost is a surface, not light: ordinary blending, so she darkens what is behind her a little.
            RenderSystem.defaultBlendFunc();
            draw(pose, SKIN, ghost);
            // Polarization, fields and sweeps are emitted light: additive, as the shield bubble is.
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            draw(pose, SKIN, skin);
            draw(pose, GLOW, glow);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    // ------------------------------------------------------------------ snapshots

    private static void advanceSnapshot(ClientLevel level, long ship, ShipSkin entry, BlockRegion box,
            Optional<HullFieldStateProjection.Detail> detail, long tick) {
        List<int[]> emitters = new ArrayList<>();
        StringBuilder key = new StringBuilder(box.toString());
        detail.ifPresent(d -> {
            for (HullFieldStateProjection.Emitter emitter : d.emitters()) {
                emitters.add(new int[] {emitter.cell().x(), emitter.cell().y(), emitter.cell().z()});
                key.append('|').append(emitter.cell());
            }
            for (HullFieldStateProjection.Field field : d.fields()) {
                key.append('#').append(field.id()).append(':').append(field.nonce()).append(':')
                        .append(field.phase());
            }
        });
        String wanted = key.toString();
        boolean stale = !wanted.equals(entry.builtFor) || tick - entry.builtTick > REBUILD_TICKS;
        if (entry.building || (!stale && entry.skin != null)) {
            return;
        }
        if (entry.solid == null || !wanted.equals(entry.snapshotFor)) {
            long cells = (long) (box.max().x() - box.min().x() + 3) * (box.max().y() - box.min().y() + 3)
                    * (box.max().z() - box.min().z() + 3);
            if (cells > 4_000_000L) {
                // Larger than any hull this is fitted to: drawn without a skin.
                return;
            }
            entry.region = BlockRegion.between(new BlockCell(box.min().x() - 1, box.min().y() - 1, box.min().z() - 1),
                    new BlockCell(box.max().x() + 1, box.max().y() + 1, box.max().z() + 1));
            entry.solid = new boolean[(int) cells];
            entry.colour = new int[(int) cells];
            entry.sealed = new boolean[(int) cells];
            entry.cursor = 0;
            entry.emitters = emitters;
            entry.snapshotFor = wanted;
        }
        BlockRegion region = entry.region;
        if (entry.cursor == 0 && !chunksLoaded(level, region)) {
            // Her blocks are still arriving: a snapshot now would read the missing chunks as air, and the skin
            // would keep those holes until its next rebuild.
            return;
        }
        if (snapshotBudget <= 0) {
            return;
        }
        int sizeX = region.max().x() - region.min().x() + 1;
        int sizeY = region.max().y() - region.min().y() + 1;
        int total = entry.solid.length;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int end = Math.min(total, entry.cursor + snapshotBudget);
        snapshotBudget -= end - entry.cursor;
        for (int index = entry.cursor; index < end; index++) {
            int x = index % sizeX + region.min().x();
            int y = (index / sizeX) % sizeY + region.min().y();
            int z = index / (sizeX * sizeY) + region.min().z();
            pos.set(x, y, z);
            BlockState state = level.getBlockState(pos);
            if (state.is(DefenseRegistrations.BREACH_FIELD_BLOCK)) {
                // Shut, as the server's shell counts it: the room behind a sealed hole is not her outside.
                entry.sealed[index] = true;
                continue;
            }
            if (state.isAir()) {
                continue;
            }
            if (state.getCollisionShape(level, pos).isEmpty()) {
                continue;
            }
            entry.solid[index] = true;
            entry.colour[index] = state.getMapColor(level, pos).col;
        }
        entry.cursor = end;
        if (end < total) {
            return;
        }
        HullSkin.Snapshot snapshot = new HullSkin.Snapshot(region.min().x(), region.min().y(), region.min().z(),
                sizeX, sizeY, region.max().z() - region.min().z() + 1, entry.solid, entry.colour, entry.sealed);
        List<int[]> forEmitters = entry.emitters;
        entry.solid = null;
        entry.colour = null;
        entry.sealed = null;
        entry.building = true;
        entry.builtFor = wanted;
        entry.builtTick = tick;
        BUILDER.execute(() -> {
            long started = System.nanoTime();
            try {
                entry.skin = HullSkin.build(snapshot, forEmitters);
                if (DIAGNOSTICS) {
                    LOG.info("ADR-0148 skin for ship {}: {} faces{} in {} ms", ship, entry.skin.size(),
                            entry.skin.cut() ? " (cut)" : "", (System.nanoTime() - started) / 1_000_000);
                }
            } catch (RuntimeException failure) {
                LOG.warn("ADR-0148 skin for ship {} could not be built: {}", ship, failure.toString());
            } finally {
                entry.building = false;
            }
        });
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

    // ------------------------------------------------------------------ passes

    private static int polarization(Draw draw, HullSkin skin, HullFieldStateProjection.Detail detail,
            HullFieldClientStore.State state, int budget, List<Quad> out) {
        List<HullFieldStateProjection.Emitter> emitters = detail.emitters();
        double[] front = new double[emitters.size()];
        for (int e = 0; e < emitters.size(); e++) {
            HullFieldStateProjection.Emitter emitter = emitters.get(e);
            front[e] = emitter.online() && emitter.activationAge() < HullFieldStateProjection.MAX_AGE
                    ? (draw.now - state.startOf(emitter.activationAge())) * SPREAD_BLOCKS_PER_TICK : -1.0;
        }
        int drawn = 0;
        for (int face = 0; face < skin.size() && drawn < budget; face++) {
            double reached = -1.0;
            double behind = Double.MAX_VALUE;
            for (int e = 0; e < Math.min(front.length, skin.emitters()); e++) {
                float distance = skin.distance(e, face);
                if (front[e] >= distance) {
                    reached = 1.0;
                    behind = Math.min(behind, front[e] - distance);
                }
            }
            if (reached < 0) {
                continue;
            }
            ShieldRegion region = regionOf(skin, face);
            HullFieldStateProjection.Section section = detail.sections().get(region);
            double base = section == null ? 0.14 : switch (section.band()) {
                case STRONG -> 0.34;
                case FAIR -> 0.25;
                case LOW -> 0.15;
                case DEPLETED -> 0.06;
            };
            if (section != null && (section.band() == HullFieldBand.LOW || section.band() == HullFieldBand.DEPLETED
                    || section.state() == SectionState.FAILING)) {
                base *= flicker(draw.now, skin.x(face) * 31 + skin.z(face) * 17);
            }
            double shimmer = 0.75
                    + 0.25 * Math.sin(draw.now * 0.12 + (skin.x(face) + skin.y(face) + skin.z(face)) * 0.6);
            double alpha = base * shimmer;
            if (behind < 2.5) {
                // The spreading front: a bright band just behind it.
                alpha += 0.70 * (1.0 - behind / 2.5);
            }
            out.add(draw.face(skin, face, 0.03, BLUE, alpha, draw.now * 0.01));
            drawn++;
        }
        return drawn;
    }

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
        if (position < 0.0 || position > 1.05) {
            return 0;
        }
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int face = 0; face < skin.size(); face++) {
            minZ = Math.min(minZ, skin.z(face));
            maxZ = Math.max(maxZ, skin.z(face));
        }
        double plane = maxZ - position * (maxZ - minZ);
        int colour = stealth.mode() == StealthMode.CLOAK ? HOT : 0xC9B6FF;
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

    private static int moment(Draw draw, HullSkin skin, HullFieldClientStore.Effect effect, CloakVisibility.Mode mode,
            int budget, List<Quad> skinOut, List<Quad> glowOut) {
        HullFieldEventProjection event = effect.event();
        double age = draw.now - effect.startTick();
        if (age < 0 || age > HullFieldClientStore.EFFECT_TICKS) {
            return 0;
        }
        double px = event.point().x();
        double py = event.point().y();
        double pz = event.point().z();
        int colour = BLUE;
        double reach;
        double strength;
        switch (event.kind()) {
            case POLARIZED_IMPACT -> {
                reach = 1.0 + age * 0.45;
                strength = 0.7;
                glowOut.add(draw.flare(px, py, pz, 2.6 * (1.0 - age / 14.0), HOT, Math.max(0.0, 1.0 - age / 12.0)));
            }
            case CLOAKED_HIT -> {
                if (age > 10) {
                    return 0;
                }
                reach = 3.0;
                strength = 0.5 * (1.0 - age / 10.0);
                colour = 0xC9B6FF;
            }
            case FIRE_EXPOSURE -> {
                reach = 2.0 + age * 0.2;
                strength = 0.4;
                colour = 0xC9B6FF;
            }
            case EMITTER_FAILURE -> {
                reach = 1.5;
                strength = 0.6 * flicker(draw.now, 7);
                colour = 0xFFB347;
                glowOut.add(draw.flare(px, py, pz, 0.8, 0xFFB347, 0.8 * (1.0 - age / 30.0)));
            }
            default -> {
                return 0;
            }
        }
        if (mode == CloakVisibility.Mode.HIDDEN && event.kind() != HullFieldEventProjection.Kind.CLOAKED_HIT) {
            return 0;
        }
        int drawn = 0;
        for (int face = 0; face < skin.size() && drawn < budget; face++) {
            double dx = skin.x(face) + 0.5 - px;
            double dy = skin.y(face) + 0.5 - py;
            double dz = skin.z(face) + 0.5 - pz;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double ring = event.kind() == HullFieldEventProjection.Kind.POLARIZED_IMPACT
                    ? Math.max(0.0, 1.0 - Math.abs(d - reach) / 1.2) * (1.0 - age / HullFieldClientStore.EFFECT_TICKS)
                    : Math.max(0.0, 1.0 - d / reach);
            if (ring <= 0.02) {
                continue;
            }
            skinOut.add(draw.face(skin, face, 0.05, colour, strength * ring, draw.now * 0.03));
            drawn++;
        }
        return drawn;
    }

    private static void fields(ClientLevel level, Draw draw, HullFieldStateProjection.Detail detail,
            HullFieldClientStore.State state, List<Quad> glow, List<Quad> skin) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (HullFieldStateProjection.Field field : detail.fields()) {
            if (!field.phase().hasBlocks()) {
                continue;
            }
            double start = state.startOf(field.formAge());
            double age = draw.now - start;
            double projection = Math.max(1, field.projectionTicks());
            boolean forming = field.phase() == BreachFieldPhase.FORMING || age < field.formTicks();
            if (forming && age >= 0 && age < projection) {
                // The projection: a pulse from the emitter to the rim along her surface.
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
                    glow.add(draw.flare(from.x() + 0.5, from.y() + 0.5, from.z() + 0.5, 1.6, HOT, 1.0 - age / 4.0));
                }
            }
            double spread = age - projection;
            if (spread >= 0 && spread < 3) {
                BlockCell rim = field.arrival();
                glow.add(draw.flare(rim.x() + 0.5, rim.y() + 0.5, rim.z() + 0.5, 1.2, HOT, 1.0 - spread / 3.0));
            }
            boolean unstable = field.phase() == BreachFieldPhase.UNSTABLE;
            for (Map.Entry<BlockCell, Integer> cell : field.cells().entrySet()) {
                double lit = spread - cell.getValue();
                if (lit < 0) {
                    continue;
                }
                BlockCell c = cell.getKey();
                // A thin membrane, not a cube: only the faces that look out of the field onto open air are drawn, so
                // a hole patched several cells deep reads as one surface on each side.
                double shimmer = 0.75 + 0.25 * Math.sin(draw.now * 0.15 + c.x() * 0.7 + c.y() * 0.5 + c.z() * 0.3);
                double glint = Math.pow(Math.max(0.0, Math.sin(draw.now * 0.08 + (c.x() + c.y() + c.z()) * 0.45)), 8);
                double alpha = 0.20 * shimmer + 0.22 * glint;
                int colour = FIELD;
                if (unstable) {
                    double f = flicker(draw.now, c.x() * 13 + c.y() * 7 + c.z() * 3);
                    alpha *= f;
                    colour = f < 0.55 ? 0xFFB347 : FIELD;
                }
                if (lit < 6) {
                    // Just filled: a bright flash that settles into the membrane.
                    alpha = Math.max(alpha, 0.75 * (1.0 - lit / 6.0));
                    colour = lit < 2 ? HOT : colour;
                }
                for (int d = 0; d < 6; d++) {
                    int[] n = HullSkin.DIRECTIONS[d];
                    BlockCell beyond = c.offset(n[0], n[1], n[2]);
                    if (field.cells().containsKey(beyond)) {
                        continue;
                    }
                    pos.set(beyond.x(), beyond.y(), beyond.z());
                    BlockState next = level.getBlockState(pos);
                    if (next.is(DefenseRegistrations.BREACH_FIELD_BLOCK) || next.isSolidRender(level, pos)) {
                        continue;
                    }
                    skin.add(draw.cubeFace(c.x(), c.y(), c.z(), d, -0.04, colour, alpha, draw.now * 0.02));
                }
            }
        }
        for (HullFieldClientStore.Effect effect : HullFieldClient.store().effects()) {
            HullFieldEventProjection event = effect.event();
            if (event.engineId() != state.projection().engineId()) {
                continue;
            }
            double age = draw.now - effect.startTick();
            if (event.kind() == HullFieldEventProjection.Kind.FIELD_HIT && age < 12) {
                glow.add(draw.flare(event.point().x(), event.point().y(), event.point().z(), 1.5, HOT,
                        1.0 - age / 12.0));
            }
            if (event.kind() == HullFieldEventProjection.Kind.FIELD_COLLAPSE && age < 16) {
                glow.add(draw.flare(event.point().x(), event.point().y(), event.point().z(), 2.5 + age * 0.1,
                        0xFFB347, 0.8 * (1.0 - age / 16.0)));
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

    /** What every pass needs to place a quad in the camera's frame. */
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

    /** The section a face looks out of: the region whose outward axis is the face's normal. */
    private static ShieldRegion regionOf(HullSkin skin, int face) {
        int[] n = HullSkin.DIRECTIONS[skin.direction(face)];
        ShieldRegion best = ShieldRegion.FORWARD;
        double bestDot = -2;
        for (ShieldRegion region : ShieldRegion.values()) {
            double dot = region.outwardAxis().x() * n[0] + region.outwardAxis().y() * n[1]
                    + region.outwardAxis().z() * n[2];
            if (dot > bestDot) {
                bestDot = dot;
                best = region;
            }
        }
        return best;
    }

    private static double flicker(double now, int seed) {
        double phase = Math.sin(now * 0.9 + seed) * Math.sin(now * 0.37 + seed * 0.5);
        return 0.35 + 0.65 * Math.abs(phase);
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

    private static void draw(Matrix4f pose, ResourceLocation texture, List<Quad> quads) {
        if (quads.isEmpty()) {
            return;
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
    }
}
