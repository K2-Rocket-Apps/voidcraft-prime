package dev.voidcraft.adapter.fabric.client.propulsion;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.client.propulsion.ThrusterTrailHistory;
import dev.voidcraft.client.propulsion.ThrusterWakeGeometry;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeDetail;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Draws every ship's exhaust a client can currently see.
 *
 * <p><b>Fire, or plain jets.</b> {@link EngineFireRenderer} draws it, with its own shaders: this class finds the ships,
 * their nozzles and what they blow against, and keeps {@link EngineFires} told of what burns. What follows is the plain
 * jets, which are what is drawn when an engine shader does not load or the depth cannot be read.
 *
 * <p>They mirror {@code WeaponBeamRenderer}'s
 * technique: bounded work, geometry resolved before any buffer begins, sorted alpha bodies followed
 * by additive hot cores, and depth writes disabled for translucent exhaust.
 *
 * <p>This class decides only two things: how far away each ship's exhaust is, and which vertices
 * that puts in the buffer. All of the geometry comes from {@link ThrusterPlumeGeometry}, all of the
 * colours and sizes from {@link ThrusterPlumeStyle}, and the authoritative magnitude behind every
 * plume from the server — nothing here derives a burn from velocity, from a key press, or from the
 * client's own physics.
 *
 * <p><b>What bounds the work.</b> The plume and world-space history stores separately cap their
 * contributions, so the worst case is {@link #MAX_QUADS_PER_FRAME} quads.
 * Distance then takes most frames well below it: past a class's
 * {@link ThrusterPlumeStyle#lodAggregateMetres()} a ship's whole bank collapses to at most
 * {@link ThrusterPlumeStyle#AGGREGATE_GLOWS_PER_SHIP} glows, and past
 * {@link ThrusterPlumeBroadcast#INTEREST_RADIUS_METRES} — the radius inside which a server tells a
 * client about a burn at all — nothing is drawn.
 */
public final class ThrusterPlumeRenderer {

    /** The exact combined ceiling of attached jets and deposited wake segments. */
    public static final int MAX_QUADS_PER_FRAME = ThrusterPlumeStyle.MAX_QUADS_PER_FRAME
            + ThrusterTrailHistory.MAX_TRAIL_QUADS;

    /** How far before its nozzle an engine's light is taken to come from, metres. */
    private static final double LIGHT_BEFORE_NOZZLE = 0.5;
    /** What is blown off water. */
    private static final int SPRAY = 0xDCE8F0;

    private ThrusterPlumeRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        EngineShaders.register();
        SwivelEngineRenderer.registerAll();
        LightLayer.drawsLast(ThrusterPlumeRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        boolean secondary = RenderPass.secondary();
        if (!ThrusterPlumeClientState.beginRender(context.world(), secondary)) {
            return;
        }
        long tick = ThrusterPlumeClientState.tick();
        double partialTick = clampUnit(context.tickDelta());
        List<ThrusterPlumeEffects.ShipExhaust> exhaust = ThrusterPlumeClientState.drawn();
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        List<ThrusterPlumeGeometry.Quad> quads = new ArrayList<>();
        List<ThrusterTrailHistory.Source> newTrailPoints = new ArrayList<>();
        boolean reducedMotion = AccessibilityHolder.get().motionReduced();
        boolean steadyLight = reducedMotion
                || AccessibilityHolder.get().flashReduced();
        for (ThrusterPlumeEffects.ShipExhaust ship : exhaust) {
            Optional<Matrix4dc> shipToWorld =
                    ClientShips.engine().renderShipToWorld(context.world(), ship.shipId());
            // ADR-0148: a ship hidden from this player leaves no wake, and the wake she left is forgotten.
            if (shipToWorld.isEmpty() || ClientShips.engine().hides(ship.shipId())) {
                if (!secondary) {
                    ThrusterPlumeClientState.trails().forgetShip(ship.shipId());
                }
                continue;
            }
            Matrix4dc anchored = ThrusterPlumeGeometry.anchoredTransform(
                    shipToWorld.get(), ship.modelAnchor());
            for (ThrusterPlumeEffects.Plume plume : ship.plumes()) {
                ResourceLocation block = blockOf(ship.modelAnchor(), plume.sample(), context.world());
                if (block != null && !secondary) {
                    SwivelEngineRenderer.aim(ship.modelAnchor(), plume.sample(), context.world(), now(partialTick));
                }
                try {
                    newTrailPoints.add(trailSource(ship, plume, anchored, block,
                            drawn(ship.modelAnchor(), plume.sample(), block, context.world(), partialTick)));
                } catch (IllegalArgumentException collapsed) {
                    // A transient invalid transform creates no history point.
                }
            }
        }
        if (reducedMotion && !secondary) {
            ThrusterPlumeClientState.trails().clear();
        } else if (!secondary) {
            ThrusterPlumeClientState.trails().advance(tick, newTrailPoints);
        }
        if (EngineShaders.loaded()
                && fires(context, exhaust, tick, partialTick, secondary, reducedMotion, steadyLight)) {
            return;
        }
        for (ThrusterPlumeEffects.ShipExhaust ship : exhaust) {
            if (ClientShips.engine().hides(ship.shipId())) {
                // ADR-0148: no plume on a ship hidden from this player, from the frame she is hidden.
                continue;
            }
            Optional<Matrix4dc> shipToWorld =
                    ClientShips.engine().renderShipToWorld(context.world(), ship.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only, matching ShieldFieldRenderer and WeaponBeamRenderer:
                // a ship absent for one frame during a client-side load loses nothing, because the
                // store keeps expiring its plumes on its own clock regardless.
                continue;
            }
            Matrix4dc anchored = ThrusterPlumeGeometry.anchoredTransform(shipToWorld.get(), ship.modelAnchor());
            List<ThrusterPlumeGeometry.Emission> emissions = emissionsOf(ship, context.world(), partialTick);
            if (emissions.isEmpty()) {
                continue;
            }
            double range = ThrusterPlumeGeometry.nearestRangeMetres(
                    anchored, emissions, viewpoint);
            ThrusterPlumeDetail detail = ThrusterPlumeDetail.select(
                    range,
                    aggregateThresholdOf(emissions),
                    ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES);
            quads.addAll(ThrusterPlumeGeometry.buildShip(
                    anchored, emissions, detail, viewpoint, tick + partialTick, steadyLight));
        }
        for (ThrusterTrailHistory.Trail trail : ThrusterPlumeClientState.trails().snapshot(tick)) {
            if (ClientShips.engine().renderShipToWorld(context.world(), trail.shipId()).isEmpty()
                    || ClientShips.engine().hides(trail.shipId())) {
                if (!secondary) {
                    ThrusterPlumeClientState.trails().forgetShip(trail.shipId());
                }
                continue;
            }
            quads.addAll(ThrusterPlumeGeometry.buildTrail(trail, tick, viewpoint));
        }
        if (quads.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            // position_color multiplies every vertex colour by the shader's colour modulator, and
            // nothing in this pass owns it. ShieldFieldRenderer sets it for the same reason;
            // relying on whichever renderer ran first having left it white is not a contract.
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            // Alpha body first preserves its hue; adding every overlapping layer bleaches it white.
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            drawBatch(ThrusterFlameMaterial.sortedBody(quads,
                    new Vector3d(context.camera().getLookVector())), pose, false);
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            drawBatch(quads, pose, true);
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** Draws the exhaust as fire; false when it cannot, and the plain jets are to be drawn. */
    private static boolean fires(WorldRenderContext context, List<ThrusterPlumeEffects.ShipExhaust> exhaust, long tick,
            double partialTick, boolean secondary, boolean still, boolean calm) {
        EngineFires fires = ThrusterPlumeClientState.fires();
        if (!secondary) {
            double now = now(partialTick);
            Set<Long> burning = new HashSet<>();
            for (ThrusterPlumeEffects.ShipExhaust ship : exhaust) {
                burning.add(ship.shipId());
                fires.observe(ship.shipId(), ship.modelAnchor(), ship.plumes(),
                        sample -> look(ship.modelAnchor(), sample, context.world()).act(), now);
            }
            fires.ships().forEach((ship, anchor) -> {
                if (!burning.contains(ship)) {
                    fires.observe(ship, anchor, List.of(), sample -> EngineLook.Act.PUFF, now);
                }
            });
        }
        Vec3 eye = context.camera().getPosition();
        Vector3d camera = new Vector3d(eye.x, eye.y, eye.z);
        List<EngineFireRenderer.Jet> jets = new ArrayList<>();
        for (Map.Entry<Long, ModelPoint> ship : fires.ships().entrySet()) {
            Optional<Matrix4dc> place = ClientShips.engine().renderShipToWorld(context.world(), ship.getKey());
            if (place.isEmpty() || ClientShips.engine().hides(ship.getKey())) {
                // ADR-0148: no fire on a ship hidden from this player, from the frame she is hidden.
                continue;
            }
            Matrix4dc anchored = ThrusterPlumeGeometry.anchoredTransform(place.get(), ship.getValue());
            for (EngineFires.Fire fire : fires.of(ship.getKey())) {
                jet(context.world(), ship.getKey(), ship.getValue(), anchored, fire, camera, partialTick)
                        .ifPresent(jets::add);
            }
        }
        List<EngineFireRenderer.Streak> wakes = new ArrayList<>();
        for (ThrusterTrailHistory.Trail trail : ThrusterPlumeClientState.trails().snapshot(tick)) {
            if (ClientShips.engine().renderShipToWorld(context.world(), trail.shipId()).isPresent()
                    && !ClientShips.engine().hides(trail.shipId())) {
                wakes.add(new EngineFireRenderer.Streak(trail,
                        ThrusterWakeGeometry.ribs(trail, tick + partialTick, camera)));
            }
        }
        if (jets.isEmpty() && wakes.isEmpty()) {
            return true;
        }
        // The clock wraps after 50 minutes, so that the noise keeps its precision in an old world.
        float seconds = still ? 0.0f : (float) ((context.world().getGameTime() % 60_000L + partialTick) / 20.0);
        try {
            return EngineFireRenderer.draw(context.matrixStack().last().pose(), context.camera().getLookVector(),
                    jets, wakes, camera, seconds, calm);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    private static Optional<EngineFireRenderer.Jet> jet(ClientLevel level, long ship, ModelPoint anchor,
            Matrix4dc anchored, EngineFires.Fire fire, Vector3d camera, double partialTick) {
        ResourceLocation block = blockOf(anchor, fire.sample(), level);
        ActuatorPlumeSample sample = drawn(anchor, fire.sample(), block, level, partialTick);
        ThrusterTrailHistory.WorldPoint nozzle;
        try {
            nozzle = ThrusterPlumeGeometry.nozzleWorld(anchored, sample, nozzleOffsetMetres(block));
        } catch (IllegalArgumentException collapsed) {
            return Optional.empty();
        }
        Vector3d mouth = new Vector3d(nozzle.x(), nozzle.y(), nozzle.z());
        if (mouth.distance(camera) > ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES) {
            return Optional.empty();
        }
        Vector3d along = anchored.transformDirection(new Vector3d(sample.exhaustDirection().x(),
                sample.exhaustDirection().y(), sample.exhaustDirection().z())).normalize();
        EngineLook look = look(block, sample);
        ThrusterPlumeStyle.Palette palette = palette(block, sample);
        Vector3d wall = new Vector3d();
        int[] ground = {0};
        double clear = blockedAt(level, mouth, along, look.lengthAt(fire.thrust())
                * (look.act() == EngineLook.Act.COLUMN ? EngineLook.DUST_REACH : 1.0), wall, ground);
        EngineFireRenderer.Hull hull = new EngineFireRenderer.Hull(ship, level, lightSource(anchor,
                block == null ? sample : SwivelEngineRenderer.still(anchor, fire.sample(), level), block),
                new Vector3d(along).mul(LIGHT_BEFORE_NOZZLE).add(mouth).sub(camera),
                new Quaternionf(anchored.getNormalizedRotation(new Quaterniond()).invert()));
        return Optional.of(new EngineFireRenderer.Jet(fire, look, palette, mouth.sub(camera), along, wall, clear,
                ground[0], hull));
    }

    /**
     * Where a jet's light stands among the ship's own blocks: a fixed place before the nozzle, whatever stands in the
     * jet's way, so that one picture of those blocks lasts.
     */
    static Vector3d lightSource(ModelPoint anchor, ActuatorPlumeSample sample, ResourceLocation block) {
        return new Vector3d(sample.exhaustDirection().x(), sample.exhaustDirection().y(),
                sample.exhaustDirection().z()).normalize().mul(nozzleOffsetMetres(block) + LIGHT_BEFORE_NOZZLE)
                .add(anchor.x() + sample.position().x(), anchor.y() + sample.position().y(),
                        anchor.z() + sample.position().z());
    }

    /**
     * How far along a jet the first block or water of the world stands in its way, and which way that faces. A ship's
     * own blocks are not in the world but in the shipyard, so a jet is never stopped by its own hull here. Its colour,
     * for the dust it gives, goes into {@code ground}.
     */
    private static double blockedAt(ClientLevel level, Vector3d from, Vector3d along, double length, Vector3d wall,
            int[] ground) {
        Vec3 start = new Vec3(from.x, from.y, from.z);
        Vec3 end = start.add(along.x * length, along.y * length, along.z * length);
        if (Math.max(from.y, end.y) < level.getMinBuildHeight()
                || Math.min(from.y, end.y) > level.getMaxBuildHeight()) {
            return Double.POSITIVE_INFINITY;
        }
        BlockHitResult hit = BlockGetter.traverseBlocks(start, end, level, (blocks, cell) -> {
            var state = blocks.getBlockState(cell);
            if (state.isAir()) {
                return null;
            }
            var shape = state.getFluidState().isEmpty() ? state.getCollisionShape(blocks, cell) : Shapes.block();
            return shape.isEmpty() ? null : shape.clip(start, end, cell);
        }, blocks -> null);
        if (hit == null || hit.isInside()) {
            return Double.POSITIVE_INFINITY;
        }
        wall.set(hit.getDirection().getStepX(), hit.getDirection().getStepY(), hit.getDirection().getStepZ());
        var on = level.getBlockState(hit.getBlockPos());
        ground[0] = on.getFluidState().isEmpty() ? on.getMapColor(level, hit.getBlockPos()).col : SPRAY;
        return hit.getLocation().distanceTo(start);
    }

    /** Seconds on the clock every engine is drawn by. */
    private static double now(double partialTick) {
        return (ThrusterPlumeClientState.tick() + partialTick) / 20.0;
    }

    /** One engine as it is drawn: a swivel engine's fire leaves its nozzle where that is now (ADR-0197). */
    private static ActuatorPlumeSample drawn(ModelPoint anchor, ActuatorPlumeSample sample, ResourceLocation block,
            ClientLevel level, double partialTick) {
        return block == null ? sample : SwivelEngineRenderer.drawn(anchor, sample, level, now(partialTick));
    }

    private static List<ThrusterPlumeGeometry.Emission> emissionsOf(
            ThrusterPlumeEffects.ShipExhaust ship, ClientLevel level, double partialTick) {
        List<ThrusterPlumeGeometry.Emission> emissions = new ArrayList<>(ship.plumes().size());
        for (ThrusterPlumeEffects.Plume plume : ship.plumes()) {
            ResourceLocation block = blockOf(ship.modelAnchor(), plume.sample(), level);
            emissions.add(emission(new ThrusterPlumeEffects.Plume(drawn(ship.modelAnchor(), plume.sample(), block,
                    level, partialTick), plume.intensity()), block));
        }
        return emissions;
    }

    /**
     * One jet: its colour and where it starts are its nozzle's.
     *
     * @param plume what the server says burns
     * @param block the block it burns in, or null while the client does not have its chunk
     */
    static ThrusterPlumeGeometry.Emission emission(ThrusterPlumeEffects.Plume plume, ResourceLocation block) {
        ActuatorPlumeSample sample = plume.sample();
        return new ThrusterPlumeGeometry.Emission(sample, plume.intensity(),
                palette(block, sample), nozzleOffsetMetres(block));
    }

    /**
     * Where one jet leaves its wake, and what sort: a little way into its flame, which starts at the mouth of its
     * nozzle, in the colours of that flame.
     *
     * @throws IllegalArgumentException when the ship's transform has collapsed
     */
    static ThrusterTrailHistory.Source trailSource(ThrusterPlumeEffects.ShipExhaust ship,
            ThrusterPlumeEffects.Plume plume, Matrix4dc anchored, ResourceLocation block) {
        return trailSource(ship, plume, anchored, block, plume.sample());
    }

    /** @param drawn the same engine where its nozzle is drawn */
    private static ThrusterTrailHistory.Source trailSource(ThrusterPlumeEffects.ShipExhaust ship,
            ThrusterPlumeEffects.Plume plume, Matrix4dc anchored, ResourceLocation block, ActuatorPlumeSample drawn) {
        EngineLook look = look(block, plume.sample());
        double thrust = plume.sample().magnitude();
        return new ThrusterTrailHistory.Source(ship.shipId(), ship.modelAnchor(), plume.sample(),
                ThrusterPlumeGeometry.nozzleWorld(anchored, drawn,
                        nozzleOffsetMetres(block) + EngineLook.STREAK_FROM * look.lengthAt(thrust)),
                look.streak(palette(block, plume.sample()), thrust));
    }

    private static ThrusterPlumeStyle.Palette palette(ResourceLocation block, ActuatorPlumeSample sample) {
        return block == null ? ThrusterPlumeStyle.defaultPalette(sample.actuatorClass())
                : ThrusterFlameMaterial.palette(block.getNamespace(), block.getPath(), sample.actuatorClass());
    }

    private static EngineLook look(ModelPoint anchor, ActuatorPlumeSample sample, ClientLevel level) {
        return look(blockOf(anchor, sample, level), sample);
    }

    private static EngineLook look(ResourceLocation block, ActuatorPlumeSample sample) {
        return EngineLook.of(block == null ? "" : block.getNamespace(), block == null ? null : block.getPath(),
                sample.actuatorClass());
    }

    /** The block an actuator is, or null while the client does not have its chunk. */
    private static ResourceLocation blockOf(ModelPoint anchor, ActuatorPlumeSample sample, ClientLevel level) {
        double x = anchor.x() + sample.position().x();
        double y = anchor.y() + sample.position().y();
        double z = anchor.z() + sample.position().z();
        if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) <= 30_000_000 && Math.abs(z) <= 30_000_000
                && y >= level.getMinBuildHeight() && y < level.getMaxBuildHeight()) {
            BlockPos rawCell = BlockPos.containing(x, y, z);
            if (level.hasChunkAt(rawCell)) {
                return BuiltInRegistries.BLOCK.getKey(level.getBlockState(rawCell).getBlock());
            }
        }
        return null;
    }

    private static double nozzleOffsetMetres(ResourceLocation block) {
        return block == null ? ThrusterPlumeStyle.NOZZLE_OFFSET_METRES
                : ThrusterFlameMaterial.nozzleOffsetMetres(block.getNamespace(), block.getPath());
    }

    /**
     * The range at which this ship's exhaust collapses to glows.
     *
     * <p>The largest threshold among the classes actually burning, so a capital ship's main
     * engines keep their nozzles for as long as their own style says even when the attitude
     * thrusters beside them have already collapsed.
     */
    private static double aggregateThresholdOf(List<ThrusterPlumeGeometry.Emission> emissions) {
        double threshold = 0.0;
        for (ThrusterPlumeGeometry.Emission emission : emissions) {
            threshold = Math.max(
                    threshold,
                    ThrusterPlumeStyle.forClass(emission.sample().actuatorClass())
                            .lodAggregateMetres());
        }
        return threshold;
    }

    private static void appendQuad(
            BufferBuilder buffer, Matrix4f pose, ThrusterPlumeGeometry.Quad quad) {
        int argb = ThrusterFlameMaterial.color(quad);
        // Never zero: a quad exists only for an emission whose intensity is in (0, 1] and every
        // style's alpha scale is in (0, 1] too, so there is no empty-quad case to skip here.
        double alphaScale = ThrusterFlameMaterial.alpha(quad);
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        double alpha = Math.min(1.0, ((argb >>> 24) & 0xFF) / 255.0 * alphaScale);
        vertex(buffer, pose, quad.a(), red, green, blue, (float) (alpha * quad.alphaA()));
        vertex(buffer, pose, quad.b(), red, green, blue, (float) (alpha * quad.alphaB()));
        vertex(buffer, pose, quad.c(), red, green, blue, (float) (alpha * quad.alphaC()));
        vertex(buffer, pose, quad.d(), red, green, blue, (float) (alpha * quad.alphaD()));
    }

    private static void drawBatch(List<ThrusterPlumeGeometry.Quad> quads, Matrix4f pose, boolean additive) {
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (var quad : quads) {
                if (ThrusterFlameMaterial.additive(quad.layer()) == additive) {
                    appendQuad(buffer, pose, quad);
                }
            }
        } finally {
            tesselator.end();
        }
    }

    private static void vertex(
            BufferBuilder buffer, Matrix4f pose, Vector3d point, float red, float green, float blue,
            float alpha) {
        buffer.vertex(pose, (float) point.x, (float) point.y, (float) point.z)
                .color(red, green, blue, alpha)
                .endVertex();
    }

    private static double clampUnit(float value) {
        if (!Float.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
