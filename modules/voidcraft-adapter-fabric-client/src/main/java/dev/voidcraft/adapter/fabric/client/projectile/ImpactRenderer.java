package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.projectile.ImpactEffects;
import dev.voidcraft.model.projectile.ImpactDetail;
import dev.voidcraft.model.projectile.ImpactEffectStyle;
import dev.voidcraft.model.projectile.ImpactPhaseWindow;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Draws every live Issue #155 impact sequence a client can currently see, mirroring {@code
 * TorpedoTrailRenderer}'s exact shape: geometry resolved before any buffer begins, {@code
 * AFTER_TRANSLUCENT}, additive blending, depth writes disabled, and bounded per-frame work.
 *
 * <p>Everything drawn here comes from {@code ProjectileClientState.impactEffects()}: this class
 * decides nothing about whether an impact happened, only how to lay its four layers — flash,
 * spark/debris, explosion, residue — out as quads. It draws no per-cell hull damage; that is
 * {@code HullImpactRenderer}'s own, separate wire event and its own, separate small debris bursts
 * per destroyed block. The two never compete for the same quad: this renderer reacts only to
 * {@code ProjectileEventPacket}'s one committed {@code IMPACT}/{@code MISS} moment per round, and
 * {@code HullImpactRenderer} only to {@code HullImpactPacket}'s per-cell damage moments — different
 * wire channels, sent by different server-side systems, so nothing here has to coordinate with it
 * beyond both existing.
 *
 * <p><b>What bounds the work.</b> {@link #MAX_QUADS_PER_FRAME} is {@link
 * ImpactEffectStyle#MAX_QUADS_PER_FRAME}, restated so a change to the model constant is visible
 * here without importing it into every call site. A sequence's own distance LOD ({@link
 * ImpactDetail}) already drops the spark/debris layer, the most expensive one, well before the cull
 * radius; a salvo past {@link ImpactEffectStyle#MAX_ACTIVE_SEQUENCES} simply has no sequence left to
 * draw, since the store itself drops the oldest one rather than queuing new ones.
 */
public final class ImpactRenderer {

    /** Restates {@link ImpactEffectStyle#MAX_QUADS_PER_FRAME}: see that constant's own javadoc. */
    public static final int MAX_QUADS_PER_FRAME = ImpactEffectStyle.MAX_QUADS_PER_FRAME;

    private ImpactRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ImpactRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        List<Prepared> prepared = new ArrayList<>();
        prepare(
                ProjectileClientState.impactEffects(),
                ProjectileClientState.tick(),
                ProjectileClientState.partialTick(clampUnit(context.tickDelta())),
                new Vector3d(camera.x, camera.y, camera.z),
                prepared, dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get().profile().targets()
                        .impactSequences());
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
     * <p>Split out for the same reason {@code TorpedoTrailRenderer.prepare} is: the whole per-frame
     * decision is then exercisable with no client running.
     *
     * @param effects the live impact-effect store
     * @param tick the client's own tick clock, which ages the store
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @param viewpoint the camera, in world space; every returned coordinate is relative to it
     * @param out cleared, then filled with one entry per quad this frame draws
     */
    static void prepare(
            ImpactEffects effects,
            long tick,
            double partialTick,
            Vector3dc viewpoint,
            List<Prepared> out) {
        prepare(effects, tick, partialTick, viewpoint, out, ImpactEffectStyle.MAX_ACTIVE_SEQUENCES);
    }

    /** Limits decorative spark bursts while preserving the core cue for every accepted impact. */
    static void prepare(ImpactEffects effects, long tick, double partialTick, Vector3dc viewpoint, List<Prepared> out,
            int detailedSequences) {
        out.clear();
        int sparksRemaining = Math.max(0, detailedSequences);
        for (ImpactEffects.Sequence sequence : effects.sequences(tick)) {
            Vector3d centre = new Vector3d(
                    sequence.worldX() - viewpoint.x(),
                    sequence.worldY() - viewpoint.y(),
                    sequence.worldZ() - viewpoint.z());
            ImpactDetail detail = ImpactDetail.select(
                    centre.length(), ImpactEffectStyle.REDUCED_BEYOND_METRES,
                    ImpactEffectStyle.MAX_DRAW_RANGE_METRES);
            if (!detail.drawsAnything()) {
                continue;
            }
            double elapsed = sequence.elapsedTicks(tick, partialTick);
            double scale = sequence.effectiveScale();
            appendFlash(sequence, centre, elapsed, scale, out);
            if (detail.drawsSparks() && sparksRemaining > 0
                    && ImpactEffectStyle.sparkWindow(sequence.kind()).isActive(elapsed)) {
                appendSparks(sequence, centre, elapsed, scale, out);
                sparksRemaining--;
            }
            appendExplosion(sequence, centre, elapsed, scale, out);
            appendResidue(sequence, centre, elapsed, scale, out);
        }
    }

    private static void appendFlash(
            ImpactEffects.Sequence sequence, Vector3d centre, double elapsed, double scale,
            List<Prepared> out) {
        ImpactPhaseWindow window = ImpactEffectStyle.flashWindow(sequence.kind());
        if (!window.isActive(elapsed)) {
            return;
        }
        double fade = 1.0 - window.progress(elapsed);
        ImpactGeometry.buildBillboard(centre, ImpactEffectStyle.FLASH_CORE_HALF_SIZE_METRES * scale)
                .ifPresent(billboard ->
                        out.add(quad(billboard, ImpactEffectStyle.FLASH_CORE_COLOR_ARGB, fade)));
        ImpactGeometry.buildBillboard(centre, ImpactEffectStyle.FLASH_GLOW_HALF_SIZE_METRES * scale)
                .ifPresent(billboard -> out.add(
                        quad(billboard, ImpactEffectStyle.flashGlowColorArgb(sequence.kind()), fade)));
    }

    private static void appendSparks(
            ImpactEffects.Sequence sequence, Vector3d centre, double elapsed, double scale,
            List<Prepared> out) {
        ImpactPhaseWindow window = ImpactEffectStyle.sparkWindow(sequence.kind());
        if (!window.isActive(elapsed)) {
            return;
        }
        double progress = window.progress(elapsed);
        double fade = 1.0 - progress;
        double throwMetres = ImpactEffectStyle.SPARK_SPREAD_METRES * scale * progress;
        for (Vector3dc direction :
                ImpactGeometry.sparkDirections(sequence.projectileVisualId(), ImpactEffectStyle.SPARK_COUNT)) {
            Vector3d sparkCentre = new Vector3d(centre).add(new Vector3d(direction).mul(throwMetres));
            ImpactGeometry.buildBillboard(sparkCentre, ImpactEffectStyle.SPARK_HALF_SIZE_METRES * scale)
                    .ifPresent(billboard -> out.add(quad(billboard, ImpactEffectStyle.SPARK_COLOR_ARGB, fade)));
        }
    }

    private static void appendExplosion(
            ImpactEffects.Sequence sequence, Vector3d centre, double elapsed, double scale,
            List<Prepared> out) {
        ImpactPhaseWindow window = ImpactEffectStyle.explosionWindow(sequence.kind());
        if (!window.isActive(elapsed)) {
            return;
        }
        double progress = window.progress(elapsed);
        double fade = 1.0 - progress;
        double radius = ImpactEffectStyle.EXPLOSION_MAX_RADIUS_METRES * scale * progress;
        ImpactGeometry.buildBillboard(centre, radius * 0.5)
                .ifPresent(billboard ->
                        out.add(quad(billboard, ImpactEffectStyle.EXPLOSION_CORE_COLOR_ARGB, fade)));
        ImpactGeometry.buildBillboard(centre, radius)
                .ifPresent(billboard -> out.add(
                        quad(billboard, ImpactEffectStyle.EXPLOSION_OUTER_COLOR_ARGB, fade * 0.7)));
    }

    private static void appendResidue(
            ImpactEffects.Sequence sequence, Vector3d centre, double elapsed, double scale,
            List<Prepared> out) {
        ImpactPhaseWindow window = ImpactEffectStyle.residueWindow(sequence.kind());
        if (!window.isActive(elapsed)) {
            return;
        }
        double fade = (1.0 - window.progress(elapsed)) * 0.6;
        double radius = ImpactEffectStyle.residueMaxRadiusMetres(sequence.kind()) * scale;
        ImpactGeometry.buildBillboard(centre, radius)
                .ifPresent(billboard -> out.add(
                        quad(billboard, ImpactEffectStyle.residueColorArgb(sequence.kind()), fade)));
    }

    /**
     * One quad resolved for this frame: its four corners, the one alpha multiplier every corner
     * shares, and the packed colour whose own alpha channel that multiplier scales.
     */
    record Prepared(Vector3d a, Vector3d b, Vector3d c, Vector3d d, double alpha, int argb) {
    }

    private static Prepared quad(TorpedoTrailGeometry.Billboard billboard, int argb, double alpha) {
        return new Prepared(
                billboard.bottomLeft(), billboard.topLeft(), billboard.topRight(), billboard.bottomRight(),
                alpha, argb);
    }

    private static void appendQuad(BufferBuilder buffer, Matrix4f pose, Prepared prepared) {
        int argb = prepared.argb();
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float baseAlpha = ((argb >>> 24) & 0xFF) / 255.0f;
        float alpha = (float) (baseAlpha * clampUnit(prepared.alpha()));
        vertex(buffer, pose, prepared.a(), red, green, blue, alpha);
        vertex(buffer, pose, prepared.b(), red, green, blue, alpha);
        vertex(buffer, pose, prepared.c(), red, green, blue, alpha);
        vertex(buffer, pose, prepared.d(), red, green, blue, alpha);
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

    private static double clampUnit(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
