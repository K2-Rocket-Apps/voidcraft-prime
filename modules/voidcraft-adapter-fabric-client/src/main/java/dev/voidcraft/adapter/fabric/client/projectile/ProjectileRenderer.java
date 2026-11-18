package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.projectile.ProjectileBroadcast;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.client.projectile.ProjectileTracks;
import dev.voidcraft.model.projectile.MunitionVisualStyle;
import dev.voidcraft.model.projectile.ProjectileBodyDetail;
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
 * Draws every guided round a client can currently see, mirroring {@code WeaponBeamRenderer}'s exact
 * shape: geometry resolved before any buffer begins, {@code AFTER_TRANSLUCENT}, depth writes
 * disabled, and bounded per-frame work.
 *
 * <p>This is the renderer ADR-0036 Decision 1 named as deferred follow-up when Issue #26 wired the
 * transport and Issue #152 added the interpolation policy. Everything it draws it reads from
 * {@code ProjectileClientState.tracks()}: it decides nothing, simulates nothing, and — because
 * {@link ProjectileTracks#sample} is the only source of a position — cannot put a round anywhere
 * the server did not say it was, give or take the bounded, conservative continuation that store
 * already documents.
 *
 * <p><b>What bounds the work.</b> The cost is a function of live tracks, capped at {@link
 * ProjectileTracks#MAX_TRACKS} by the store, never of rounds fired: a round that is forgotten stops
 * costing anything the same frame, and {@link #MAX_QUADS_PER_FRAME} is derived from the cap rather
 * than stated beside it, so the two can never drift apart. Distance culling then takes most frames
 * well below it — past a style's own {@code lodGlowOnlyMetres} a round degrades to its engine glow
 * alone, and past {@link ProjectileBroadcast#INTEREST_RADIUS_METRES} it is not drawn at all, that
 * being the radius inside which a server tells a client about a round in the first place. No mesh
 * is built per round: {@link ProjectileBodyGeometry} scales one fixed basis per munition family.
 *
 * <p>Additive blending, like the beam renderer's: an engine glow is emitted light, so it should
 * only ever add to what is already on screen, and the body is drawn in the same pass because one
 * {@code POSITION_COLOR} draw call for everything is cheaper than separating two layers that never
 * overlap destructively.
 */
public final class ProjectileRenderer {

    /**
     * The per-frame quad worst case: every live track drawn at full detail. Derived from the
     * store's own cap, so a change there cannot silently raise this ceiling.
     */
    public static final int MAX_QUADS_PER_FRAME =
            ProjectileTracks.MAX_TRACKS * MunitionVisualStyle.QUADS_PER_ROUND;

    private ProjectileRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ProjectileRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        List<Prepared> prepared = new ArrayList<>();
        prepare(
                ProjectileClientState.tracks(),
                ProjectileClientState.tick(),
                ProjectileClientState.partialTick(clampUnit(context.tickDelta())),
                new Vector3d(camera.x, camera.y, camera.z),
                prepared);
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
                for (Prepared round : prepared) {
                    appendRound(buffer, pose, round);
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
     * <p>Split out for the same reason {@code WeaponBeamRenderer} resolves geometry before it
     * begins a buffer, and for one more: the whole per-frame decision — which rounds are live,
     * where each is drawn, which family it is, and what level of detail its range earns — is then
     * exercisable with no client running, which is what pins the per-frame budget to a number
     * rather than to a comment.
     *
     * @param tracks the live track store
     * @param clientTick the client's own tick clock
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @param viewpoint the camera, in world space; every returned coordinate is relative to it
     * @param out cleared, then filled with one entry per round this frame draws
     */
    static void prepare(
            ProjectileTracks tracks,
            long clientTick,
            double partialTick,
            Vector3dc viewpoint,
            List<Prepared> out) {
        out.clear();
        ProjectilePose pose = new ProjectilePose();
        tracks.forEachTrack(track -> {
            if (track.expired(clientTick)) {
                // Still in the map until the next expire(); a stale round is not drawn frozen.
                return;
            }
            if (track.munitionKindOrdinal() == dev.voidcraft.model.projectile.MunitionKind.FLAK.ordinal()) {
                // Issue #716: a flak shell has its own body and tracer, drawn by FlakFxRenderer.
                return;
            }
            track.sample(clientTick, partialTick, pose);
            Vector3d centre = new Vector3d(
                    pose.worldX() - viewpoint.x(),
                    pose.worldY() - viewpoint.y(),
                    pose.worldZ() - viewpoint.z());
            MunitionVisualStyle style = MunitionVisualStyle.forOrdinal(track.munitionKindOrdinal());
            ProjectileBodyDetail detail = ProjectileBodyDetail.select(
                    centre.length(), style.lodGlowOnlyMetres(), ProjectileBroadcast.INTEREST_RADIUS_METRES);
            if (!detail.drawsGlow()) {
                return;
            }
            List<ProjectileBodyGeometry.Quad> quads = ProjectileBodyGeometry.build(
                    centre,
                    new Vector3d(pose.headingX(), pose.headingY(), pose.headingZ()),
                    style,
                    detail);
            if (quads.isEmpty()) {
                return;
            }
            out.add(new Prepared(quads, style));
        });
    }

    /** One round resolved for this frame: its quads, and the family whose colours they take. */
    record Prepared(List<ProjectileBodyGeometry.Quad> quads, MunitionVisualStyle style) {
    }

    private static void appendRound(BufferBuilder buffer, Matrix4f pose, Prepared round) {
        for (ProjectileBodyGeometry.Quad quad : round.quads()) {
            int argb = colorArgbFor(quad.layer(), round.style());
            float red = ((argb >> 16) & 0xFF) / 255.0f;
            float green = ((argb >> 8) & 0xFF) / 255.0f;
            float blue = (argb & 0xFF) / 255.0f;
            float alpha = ((argb >>> 24) & 0xFF) / 255.0f;
            vertex(buffer, pose, quad.a(), red, green, blue, alpha);
            vertex(buffer, pose, quad.b(), red, green, blue, alpha);
            vertex(buffer, pose, quad.c(), red, green, blue, alpha);
            vertex(buffer, pose, quad.d(), red, green, blue, alpha);
        }
    }

    /** The glow is the emissive layer; the body carries the family's hull colour. */
    private static int colorArgbFor(ProjectileBodyGeometry.Layer layer, MunitionVisualStyle style) {
        return layer == ProjectileBodyGeometry.Layer.GLOW
                ? style.glowColorArgb() : style.bodyColorArgb();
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
