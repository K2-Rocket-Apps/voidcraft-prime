package dev.voidcraft.adapter.fabric.client.pointdefense;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import dev.voidcraft.adapter.vs.client.pointdefense.PointDefenseGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.pointdefense.InterceptFlashEffects;
import dev.voidcraft.client.pointdefense.PointDefenseBurst;
import dev.voidcraft.client.pointdefense.PointDefenseTracerEffects;
import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongFunction;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Draws every point-defense tracer and kill flash a client can currently see, mirroring
 * {@code WeaponBeamRenderer}'s exact shape: geometry resolved before any buffer begins,
 * {@code AFTER_TRANSLUCENT}, additive blending, depth writes disabled, and bounded per-frame work.
 *
 * <p>Additive for the reason the beam's is: every layer here is emitted light rather than a surface,
 * so it should only ever add to what is already on screen, and a fading flash must not darken the
 * hull behind it. Streaks and flashes share one draw call — one {@code POSITION_COLOR} buffer for
 * everything is cheaper than separating layers that never overlap destructively.
 *
 * <p><b>Nothing here decides anything.</b> A burst exists because the server committed a shot, a flash
 * because it committed an interception, and both are drawn where and as committed. This class only
 * decides how far away each is and which vertices that puts in the buffer.
 *
 * <p><b>What bounds the work.</b> {@link #MAX_QUADS_PER_FRAME} is derived from the two stores' own
 * caps, never stated beside them, and {@code PointDefenseRendererTest} drives full stores through a
 * whole lifetime to hold the worst case to it. Distance culling takes most frames well below it: past
 * a streak's level-of-detail range it degrades to one ribbon, and past {@link
 * WeaponFireBroadcast#INTEREST_RADIUS_METRES} nothing is drawn at all, that being the radius inside
 * which a server tells a client about a shot in the first place.
 */
public final class PointDefenseRenderer {

    /**
     * The per-frame quad worst case: every live burst and every live flash drawn at full detail.
     * Derived, so a change to either store's cap cannot silently raise this ceiling.
     */
    public static final int MAX_QUADS_PER_FRAME =
            PointDefenseTracerStyle.MAX_QUADS_PER_FRAME + InterceptFlashStyle.MAX_QUADS_PER_FRAME;

    private PointDefenseRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(PointDefenseRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        List<Prepared> prepared = new ArrayList<>();
        prepare(
                PointDefenseClientState.tracers(),
                ProjectileClientState.flashes(),
                PointDefenseClientState.tick(),
                ProjectileClientState.tick(),
                clampUnit(context.tickDelta()),
                new Vector3d(camera.x, camera.y, camera.z),
                shipId -> VsClientShipTransforms.renderShipToWorld(context.world(), shipId),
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
                for (Prepared quad : prepared) {
                    append(buffer, pose, quad);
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
     * decision — which bursts and flashes are live, where each is drawn, in what colour, and at what
     * level of detail its range earns — is then exercisable with no client running, which is what
     * pins the per-frame budget to a number rather than to a comment.
     *
     * @param tracers the live burst store
     * @param flashes the live kill-flash store
     * @param tracerTick the point-defense clock the bursts age on
     * @param flashTick the projectile clock the flashes age on
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @param viewpoint the camera, in world space; every returned coordinate is relative to it
     * @param shipTransforms a ship's current render transform, empty when that ship is not loaded on
     *     this frame
     * @param out cleared, then filled with one entry per quad this frame draws
     */
    static void prepare(
            PointDefenseTracerEffects tracers,
            InterceptFlashEffects flashes,
            long tracerTick,
            long flashTick,
            double partialTick,
            Vector3dc viewpoint,
            LongFunction<Optional<Matrix4dc>> shipTransforms,
            List<Prepared> out) {
        out.clear();
        for (PointDefenseBurst burst : tracers.bursts(tracerTick)) {
            Optional<Matrix4dc> shipToWorld = shipTransforms.apply(burst.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only, as WeaponBeamRenderer skips a ship absent for one
                // frame: the burst keeps expiring on its own lifetime regardless.
                continue;
            }
            prepareBurst(burst, shipToWorld.get(), tracerTick, partialTick, viewpoint, out);
        }
        for (InterceptFlashEffects.Flash flash : flashes.flashes(flashTick)) {
            double remaining = flash.remainingFraction(flashTick, partialTick);
            if (remaining <= 0.0) {
                continue;
            }
            Vector3d centre = new Vector3d(
                    flash.worldX() - viewpoint.x(), flash.worldY() - viewpoint.y(), flash.worldZ() - viewpoint.z());
            for (PointDefenseGeometry.Quad quad : PointDefenseGeometry.interceptFlash(centre)) {
                out.add(flashQuad(quad, remaining));
            }
        }
    }

    private static void prepareBurst(
            PointDefenseBurst burst, Matrix4dc shipToWorld, long tick, double partialTick,
            Vector3dc viewpoint, List<Prepared> out) {
        double muzzle = burst.muzzleFlashRemaining(tick, partialTick);
        if (muzzle > 0.0) {
            PointDefenseGeometry.muzzleFlash(shipToWorld, burst.origin(), viewpoint)
                    .ifPresent(quad -> out.add(new Prepared(quad, PointDefenseTracerStyle.GLOW_COLOR_ARGB, muzzle)));
        }
        for (PointDefenseBurst.Streak streak : burst.streaks(tick, partialTick)) {
            PointDefenseGeometry.Streak geometry =
                    PointDefenseGeometry.streak(shipToWorld, streak.head(), streak.tail(), viewpoint);
            // Both ends, not the nearer one: the level of detail follows the nearer end, but a
            // coordinate that cannot be drawn is usually the far one, and selectForSpan is what
            // stops it reaching the float cast as an infinity.
            WeaponBeamDetail detail = WeaponBeamDetail.selectForSpan(
                    geometry.head().length(),
                    geometry.tail().length(),
                    PointDefenseTracerStyle.LOD_CORE_ONLY_METRES,
                    WeaponFireBroadcast.INTEREST_RADIUS_METRES);
            for (PointDefenseGeometry.Quad quad : geometry.quads(detail)) {
                out.add(streakQuad(quad));
            }
        }
    }

    /**
     * One quad resolved for this frame: where it is, what colour, and how much of it shows.
     *
     * @param quad the corners, relative to the camera
     * @param argb the packed colour, whose own alpha is scaled by {@code alpha}
     * @param alpha the fade multiplier, {@code (0, 1]}
     */
    record Prepared(PointDefenseGeometry.Quad quad, int argb, double alpha) {
    }

    /** A streak does not fade: its animation is its motion, and it is gone the moment it lands. */
    private static Prepared streakQuad(PointDefenseGeometry.Quad quad) {
        return quad.layer() == PointDefenseGeometry.Layer.STREAK_CORE
                ? new Prepared(quad, PointDefenseTracerStyle.CORE_COLOR_ARGB, PointDefenseTracerStyle.CORE_ALPHA_SCALE)
                : new Prepared(quad, PointDefenseTracerStyle.GLOW_COLOR_ARGB, PointDefenseTracerStyle.GLOW_ALPHA_SCALE);
    }

    /** The core is the white part; the soft square and both spikes carry the flash's own colour. */
    private static Prepared flashQuad(PointDefenseGeometry.Quad quad, double remaining) {
        return quad.layer() == PointDefenseGeometry.Layer.FLASH_CORE
                ? new Prepared(quad, InterceptFlashStyle.CORE_COLOR_ARGB, remaining)
                : new Prepared(quad, InterceptFlashStyle.GLOW_COLOR_ARGB,
                        remaining * InterceptFlashStyle.GLOW_ALPHA_SCALE);
    }

    private static void append(BufferBuilder buffer, Matrix4f pose, Prepared prepared) {
        int argb = prepared.argb();
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float alpha = (float) (((argb >>> 24) & 0xFF) / 255.0 * prepared.alpha());
        PointDefenseGeometry.Quad quad = prepared.quad();
        vertex(buffer, pose, quad.a(), red, green, blue, alpha);
        vertex(buffer, pose, quad.b(), red, green, blue, alpha);
        vertex(buffer, pose, quad.c(), red, green, blue, alpha);
        vertex(buffer, pose, quad.d(), red, green, blue, alpha);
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
