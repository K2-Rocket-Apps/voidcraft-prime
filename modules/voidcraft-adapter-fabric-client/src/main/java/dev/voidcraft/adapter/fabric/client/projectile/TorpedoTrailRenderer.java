package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.projectile.LaunchFlashEffects;
import dev.voidcraft.client.projectile.TorpedoTrailEffects;
import dev.voidcraft.model.projectile.LaunchFlashStyle;
import dev.voidcraft.model.projectile.MunitionVisualStyle;
import dev.voidcraft.model.projectile.TorpedoTrailStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Draws every guided round's exhaust trail and every launch flash a client can currently see,
 * mirroring {@code ProjectileRenderer}'s exact shape: geometry resolved before any buffer begins,
 * {@code AFTER_TRANSLUCENT}, additive blending, depth writes disabled, and bounded per-frame work.
 *
 * <p>Everything drawn here comes from {@code ProjectileClientState.torpedoTrails()} and {@code
 * ProjectileClientState.launchFlashes()}: this class decides nothing, simulates nothing, and cannot
 * put a trail anywhere the authoritative track did not already visit. The round's own body and its
 * engine glow are {@code ProjectileRenderer}'s: this renderer only draws what follows behind and what
 * flashed at the tube.
 *
 * <p><b>What bounds the work.</b> {@link #MAX_QUADS_PER_FRAME} is derived from the trail store's own
 * point cap and the launch-flash store's own cap, never stated beside them, so a change to either
 * cannot silently raise this ceiling. A trail's own level of detail — throttled emission, and no
 * emission at all past {@link TorpedoTrailStyle#MAX_DRAW_RANGE_METRES} — already keeps most frames
 * far below it.
 */
public final class TorpedoTrailRenderer {

    /**
     * The per-frame quad worst case: every live trail point chained into a segment, plus every live
     * launch flash at full detail.
     *
     * <p>A round with {@code k} live points contributes {@code k - 1} segments, so summed across
     * every round the segment count is at most {@code MAX_ACTIVE_POINTS - 1} — the whole budget spent
     * on a single round's chain, which is the worst case for segment count even though it can never
     * actually happen at the point-emission cadence this store enforces.
     */
    public static final int MAX_QUADS_PER_FRAME =
            (TorpedoTrailStyle.MAX_ACTIVE_POINTS - 1) + LaunchFlashStyle.MAX_QUADS_PER_FRAME;

    private TorpedoTrailRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(TorpedoTrailRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        List<Prepared> prepared = new ArrayList<>();
        prepare(
                ProjectileClientState.torpedoTrails(),
                ProjectileClientState.launchFlashes(),
                ProjectileClientState.tick(),
                ProjectileClientState.partialTick(clampUnit(context.tickDelta())),
                new Vector3d(camera.x, camera.y, camera.z),
                prepared, dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get().profile().targets()
                        .trailPoints());
        if (prepared.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (Prepared quad : prepared) {
                    appendQuad(buffer, pose, quad);
                }
            } finally {
                tesselator.end();
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /**
     * Resolves what this frame draws, without touching the graphics pipeline.
     *
     * <p>Split out for the same reason {@code ProjectileRenderer.prepare} is: the whole per-frame
     * decision is then exercisable with no client running.
     *
     * @param trails the live trail-point store
     * @param flashes the live launch-flash store
     * @param tick the client's own tick clock, which ages both stores
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @param viewpoint the camera, in world space; every returned coordinate is relative to it
     * @param out cleared, then filled with one entry per quad this frame draws
     */
    static void prepare(
            TorpedoTrailEffects trails,
            LaunchFlashEffects flashes,
            long tick,
            double partialTick,
            Vector3dc viewpoint,
            List<Prepared> out) {
        prepare(trails, flashes, tick, partialTick, viewpoint, out, TorpedoTrailStyle.MAX_ACTIVE_POINTS);
    }

    /** Limits decorative trail geometry without suppressing projectile or launch-flash cues. */
    static void prepare(TorpedoTrailEffects trails, LaunchFlashEffects flashes, long tick, double partialTick,
            Vector3dc viewpoint, List<Prepared> out, int pointBudget) {
        out.clear();
        int remainingPoints = Math.max(0, pointBudget);
        Map<Long, List<TorpedoTrailEffects.Point>> rounds = trails.pointsByRound(tick);
        int remainingRounds = 0;
        int requestedPoints = 0;
        for (List<TorpedoTrailEffects.Point> points : rounds.values()) {
            if (points.size() >= 2) {
                remainingRounds++;
                requestedPoints += points.size();
            }
        }
        boolean constrained = requestedPoints > remainingPoints;
        for (Map.Entry<Long, List<TorpedoTrailEffects.Point>> round : rounds.entrySet()) {
            List<TorpedoTrailEffects.Point> all = round.getValue();
            if (all.size() < 2) {
                continue;
            }
            int share = constrained ? Math.max(2, remainingPoints / remainingRounds) : all.size();
            remainingRounds--;
            int count = Math.min(Math.min(share, remainingPoints), all.size());
            int start = all.size() - count;
            remainingPoints -= count;
            if (count < 2) {
                continue;
            }
            MunitionVisualStyle style = MunitionVisualStyle.forOrdinal(all.get(start).munitionKindOrdinal());
            List<TorpedoTrailGeometry.Vertex> vertices = new ArrayList<>(count);
            for (int index = start; index < all.size(); index++) {
                TorpedoTrailEffects.Point point = all.get(index);
                double fraction = point.remainingFraction(tick, partialTick);
                vertices.add(new TorpedoTrailGeometry.Vertex(
                        new Vector3d(
                                point.worldX() - viewpoint.x(),
                                point.worldY() - viewpoint.y(),
                                point.worldZ() - viewpoint.z()),
                        fraction));
            }
            for (TorpedoTrailGeometry.Quad quad :
                    TorpedoTrailGeometry.buildRibbon(vertices, TorpedoTrailStyle.MAX_HALF_WIDTH_METRES)) {
                out.add(ribbonQuad(quad, style.glowColorArgb()));
            }
        }
        for (LaunchFlashEffects.Flash flash : flashes.flashes(tick)) {
            double remaining = flash.remainingFraction(tick, partialTick);
            if (remaining <= 0.0) {
                continue;
            }
            Vector3d centre = new Vector3d(
                    flash.worldX() - viewpoint.x(), flash.worldY() - viewpoint.y(), flash.worldZ() - viewpoint.z());
            // Both billboards share one centre, so one drawable-range check speaks for both: a
            // launch too far from the viewer draws neither the core nor the glow, never one alone.
            Optional<TorpedoTrailGeometry.Billboard> core =
                    TorpedoTrailGeometry.buildLaunchFlash(centre, LaunchFlashStyle.CORE_HALF_SIZE_METRES);
            if (core.isEmpty()) {
                continue;
            }
            TorpedoTrailGeometry.Billboard glow =
                    TorpedoTrailGeometry.buildLaunchFlash(centre, LaunchFlashStyle.GLOW_HALF_SIZE_METRES)
                            .orElseThrow();
            MunitionVisualStyle style = MunitionVisualStyle.forOrdinal(flash.munitionKindOrdinal());
            out.add(flashQuad(core.get(), LaunchFlashStyle.CORE_COLOR_ARGB, remaining));
            out.add(flashQuad(glow, style.glowColorArgb(), remaining * LaunchFlashStyle.GLOW_ALPHA_SCALE));
        }
    }

    /**
     * One quad resolved for this frame: its four corners, each corner's own alpha multiplier, and
     * the one colour every corner shares.
     *
     * @param a the first corner
     * @param b the second corner
     * @param c the third corner
     * @param d the fourth corner
     * @param alphaA {@code a}'s fade multiplier
     * @param alphaB {@code b}'s fade multiplier
     * @param alphaC {@code c}'s fade multiplier
     * @param alphaD {@code d}'s fade multiplier
     * @param argb the packed colour, whose own alpha channel is scaled by each corner's multiplier
     */
    record Prepared(
            Vector3d a, Vector3d b, Vector3d c, Vector3d d,
            double alphaA, double alphaB, double alphaC, double alphaD,
            int argb) {
    }

    /**
     * A ribbon segment's quad. The near end ({@code a}/{@code d}) and far end ({@code b}/{@code c})
     * fade independently, on the same fraction that tapers their width, so a segment blends smoothly
     * into its neighbours rather than showing a hard step at each point.
     */
    private static Prepared ribbonQuad(TorpedoTrailGeometry.Quad quad, int argb) {
        double alphaStart = quad.startFraction() * TorpedoTrailStyle.MAX_ALPHA_SCALE;
        double alphaEnd = quad.endFraction() * TorpedoTrailStyle.MAX_ALPHA_SCALE;
        return new Prepared(
                quad.a(), quad.b(), quad.c(), quad.d(), alphaStart, alphaEnd, alphaEnd, alphaStart, argb);
    }

    /** A flash's quad: every corner fades together, on the flash's own single clock. */
    private static Prepared flashQuad(TorpedoTrailGeometry.Billboard flash, int argb, double alpha) {
        return new Prepared(
                flash.bottomLeft(), flash.topLeft(), flash.topRight(), flash.bottomRight(),
                alpha, alpha, alpha, alpha, argb);
    }

    private static void appendQuad(BufferBuilder buffer, Matrix4f pose, Prepared prepared) {
        int argb = prepared.argb();
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float baseAlpha = ((argb >>> 24) & 0xFF) / 255.0f;
        vertex(buffer, pose, prepared.a(), red, green, blue, (float) (baseAlpha * prepared.alphaA()));
        vertex(buffer, pose, prepared.b(), red, green, blue, (float) (baseAlpha * prepared.alphaB()));
        vertex(buffer, pose, prepared.c(), red, green, blue, (float) (baseAlpha * prepared.alphaC()));
        vertex(buffer, pose, prepared.d(), red, green, blue, (float) (baseAlpha * prepared.alphaD()));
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
