package dev.voidcraft.adapter.fabric.client.weapon;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.weapon.WeaponTracerGeometry;
import dev.voidcraft.client.weapon.WeaponTracerEffects;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws every live beam discharge a client can currently see, mirroring {@code ShieldFieldRenderer}'s
 * technique: bounded per-frame work, geometry resolved before any buffer begins, and depth writes
 * disabled so an effect blends over the hull it crosses without ordering artefacts.
 *
 * <p>Resolving first is for clarity and for the early return, not for safety. On 1.20.1 a
 * zero-vertex {@code begin()}/{@code end()} is a clean no-op — {@code BufferBuilder.end} refuses
 * only when nothing is building, and {@code BufferUploader} releases an empty buffer and returns
 * without a draw — so, contrary to what {@code ShieldFieldRenderer}'s own comment says of it, an
 * empty pair throws nothing. Nothing below depends on the buffer being non-empty.
 *
 * <p>Issue #149 took a discharge from one flat quad to a layered effect — a coloured outer glow, a
 * near-white core inside it, and a camera-facing flash at each end — and switched the blend to
 * additive, because every layer here is emitted light rather than a surface: additive is what makes
 * the core read as hot where it overlaps its own glow, and what stops a fading beam from darkening
 * the hull behind it. All of the geometry comes from {@link WeaponTracerGeometry}, all of the
 * colours and lifetimes from {@link WeaponTracerStyle}, so this class decides only two things: how
 * far away each discharge is, and which vertices that puts in the buffer.
 *
 * <p><b>What bounds the work.</b> The live-tracer cap and the per-tracer quad count are pinned
 * against one another in {@link WeaponTracerStyle}, so the worst case here is
 * {@link WeaponTracerStyle#MAX_QUADS_PER_FRAME} quads — the same budget the single-quad ribbon had
 * — no matter the fire rate or the ship block count. Distance culling then takes most frames well
 * below it: past a style's own threshold a discharge degrades to its core alone, and past
 * {@link WeaponFireBroadcast#INTEREST_RADIUS_METRES} it is not drawn at all, that being the radius
 * inside which a server tells a client about a shot in the first place.
 */
public final class WeaponBeamRenderer {

    private WeaponBeamRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(WeaponBeamRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        long tick = WeaponFireClientState.tick();
        List<WeaponTracerEffects.Tracer> tracers = WeaponFireClientState.effects().tracers(tick);
        if (tracers.isEmpty()) {
            return;
        }

        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        double partialTick = clampUnit(context.tickDelta());
        List<Prepared> prepared = new ArrayList<>();
        for (WeaponTracerEffects.Tracer tracer : tracers) {
            double beamAlpha = tracer.remainingFraction(tick, partialTick);
            if (beamAlpha <= 0.0) {
                continue;
            }
            Optional<Matrix4dc> shipToWorld =
                    VsClientShipTransforms.renderShipToWorld(context.world(), tracer.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only, matching ShieldFieldRenderer: a ship absent for one
                // frame during a client-side load loses nothing, since the tracer keeps expiring on
                // its own tuned lifetime regardless.
                continue;
            }
            WeaponTracerStyle style = WeaponTracerStyle.forOrdinal(tracer.weaponKindOrdinal());
            WeaponTracerGeometry.Layered geometry = WeaponTracerGeometry.buildLayered(
                    shipToWorld.get(), tracer.origin(), tracer.endpoint(), style, viewpoint);
            // Both ends, not the nearer one: the level of detail follows the nearer end, but a
            // coordinate that cannot be drawn is usually the far one, and selectForSpan is what
            // stops it reaching the float cast below as an infinity.
            WeaponBeamDetail detail = WeaponBeamDetail.selectForSpan(
                    geometry.core().origin().length(),
                    geometry.core().endpoint().length(),
                    style.lodCoreOnlyMetres(),
                    WeaponFireBroadcast.INTEREST_RADIUS_METRES);
            if (!detail.drawsCore()) {
                continue;
            }
            prepared.add(new Prepared(
                    geometry, detail, style, tracer.hit(), beamAlpha,
                    tracer.flashRemainingFraction(tick, partialTick)));
        }
        if (prepared.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            // Additive rather than defaultBlendFunc: these layers are emitted light, so they should
            // only ever add to what is already on screen. It is also what makes the core visibly
            // hotter where it sits inside its own glow, without a second texture or a shader.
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
                for (Prepared discharge : prepared) {
                    appendDischarge(buffer, pose, discharge);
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

    private record Prepared(
            WeaponTracerGeometry.Layered geometry,
            WeaponBeamDetail detail,
            WeaponTracerStyle style,
            boolean hit,
            double beamAlpha,
            double flashAlpha) {
    }

    private static void appendDischarge(BufferBuilder buffer, Matrix4f pose, Prepared discharge) {
        List<WeaponTracerGeometry.Quad> quads =
                discharge.geometry().quads(discharge.detail(), discharge.hit());
        for (WeaponTracerGeometry.Quad quad : quads) {
            int argb = colorArgbFor(quad.layer(), discharge.style());
            double alphaScale = alphaScaleFor(quad.layer(), discharge);
            if (alphaScale <= 0.0) {
                continue;
            }
            float red = ((argb >> 16) & 0xFF) / 255.0f;
            float green = ((argb >> 8) & 0xFF) / 255.0f;
            float blue = (argb & 0xFF) / 255.0f;
            float alpha = (float) (((argb >>> 24) & 0xFF) / 255.0 * alphaScale);
            vertex(buffer, pose, quad.a(), red, green, blue, alpha);
            vertex(buffer, pose, quad.b(), red, green, blue, alpha);
            vertex(buffer, pose, quad.c(), red, green, blue, alpha);
            vertex(buffer, pose, quad.d(), red, green, blue, alpha);
        }
    }

    /** The core is the near-white layer; every other layer carries the mount kind's own colour. */
    private static int colorArgbFor(WeaponTracerGeometry.Layer layer, WeaponTracerStyle style) {
        return layer == WeaponTracerGeometry.Layer.CORE
                ? style.coreColorArgb() : style.glowColorArgb();
    }

    /** The ribbons fade on the beam's clock; the two flashes fade on their own shorter one. */
    private static double alphaScaleFor(WeaponTracerGeometry.Layer layer, Prepared discharge) {
        return switch (layer) {
            case CORE -> discharge.beamAlpha() * discharge.style().coreAlphaScale();
            case GLOW -> discharge.beamAlpha() * discharge.style().glowAlphaScale();
            case MUZZLE_FLASH, IMPACT_FLASH -> discharge.flashAlpha();
        };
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
