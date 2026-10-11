package dev.voidcraft.adapter.fabric.client.propulsion;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.model.propulsion.ThrusterPlumeDetail;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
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
 * Draws every ship's exhaust a client can currently see, mirroring {@code WeaponBeamRenderer}'s
 * technique: bounded per-frame work, geometry resolved before any buffer begins, additive blending
 * because every layer is emitted light, and depth writes disabled so a plume blends over the hull
 * it is welded to without ordering artefacts.
 *
 * <p>This class decides only two things: how far away each ship's exhaust is, and which vertices
 * that puts in the buffer. All of the geometry comes from {@link ThrusterPlumeGeometry}, all of the
 * colours and sizes from {@link ThrusterPlumeStyle}, and the authoritative magnitude behind every
 * plume from the server — nothing here derives a burn from velocity, from a key press, or from the
 * client's own physics.
 *
 * <p><b>What bounds the work.</b> The store's caps bound the plume count, so the worst case is
 * {@link ThrusterPlumeStyle#MAX_QUADS_PER_FRAME} quads whatever a capital ship's thruster count is.
 * Distance then takes most frames well below it: past a class's
 * {@link ThrusterPlumeStyle#lodAggregateMetres()} a ship's whole bank collapses to at most
 * {@link ThrusterPlumeStyle#AGGREGATE_GLOWS_PER_SHIP} glows, and past
 * {@link ThrusterPlumeBroadcast#INTEREST_RADIUS_METRES} — the radius inside which a server tells a
 * client about a burn at all — nothing is drawn.
 */
public final class ThrusterPlumeRenderer {

    private ThrusterPlumeRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ThrusterPlumeRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        long tick = ThrusterPlumeClientState.tick();
        double partialTick = clampUnit(context.tickDelta());
        List<ThrusterPlumeEffects.ShipExhaust> exhaust =
                ThrusterPlumeClientState.effects().exhaust(tick, partialTick);
        if (exhaust.isEmpty()) {
            return;
        }

        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        List<ThrusterPlumeGeometry.Quad> quads = new ArrayList<>();
        for (ThrusterPlumeEffects.ShipExhaust ship : exhaust) {
            Optional<Matrix4dc> shipToWorld =
                    VsClientShipTransforms.renderShipToWorld(context.world(), ship.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only, matching ShieldFieldRenderer and WeaponBeamRenderer:
                // a ship absent for one frame during a client-side load loses nothing, because the
                // store keeps expiring its plumes on its own clock regardless.
                continue;
            }
            Matrix4dc anchored = ThrusterPlumeGeometry.anchoredTransform(shipToWorld.get(), ship.modelAnchor());
            List<ThrusterPlumeGeometry.Emission> emissions = emissionsOf(ship);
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
                    anchored, emissions, detail, viewpoint));
        }
        if (quads.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            // Additive, like the beam renderer: a plume is emitted light, so it only ever adds to
            // what is already on screen, and the core reads as hot where it sits inside its glow.
            RenderSystem.blendFunc(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            // position_color multiplies every vertex colour by the shader's colour modulator, and
            // nothing in this pass owns it. ShieldFieldRenderer sets it for the same reason;
            // relying on whichever renderer ran first having left it white is not a contract.
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (ThrusterPlumeGeometry.Quad quad : quads) {
                    appendQuad(buffer, pose, quad);
                }
            } finally {
                tesselator.end();
            }
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    private static List<ThrusterPlumeGeometry.Emission> emissionsOf(
            ThrusterPlumeEffects.ShipExhaust ship) {
        List<ThrusterPlumeGeometry.Emission> emissions = new ArrayList<>(ship.plumes().size());
        for (ThrusterPlumeEffects.Plume plume : ship.plumes()) {
            emissions.add(new ThrusterPlumeGeometry.Emission(plume.sample(), plume.intensity()));
        }
        return emissions;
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
        ThrusterPlumeStyle style = ThrusterPlumeStyle.forClass(quad.actuatorClass());
        int argb = colorArgbFor(quad, style);
        // Never zero: a quad exists only for an emission whose intensity is in (0, 1] and every
        // style's alpha scale is in (0, 1] too, so there is no empty-quad case to skip here.
        double alphaScale = alphaScaleFor(quad, style);
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float alpha = (float) Math.min(
                1.0, ((argb >>> 24) & 0xFF) / 255.0 * alphaScale);
        vertex(buffer, pose, quad.a(), red, green, blue, alpha);
        vertex(buffer, pose, quad.b(), red, green, blue, alpha);
        vertex(buffer, pose, quad.c(), red, green, blue, alpha);
        vertex(buffer, pose, quad.d(), red, green, blue, alpha);
    }

    /** The core and the nozzle flare are the hot layer; the rest carry the actuator's colour. */
    private static int colorArgbFor(ThrusterPlumeGeometry.Quad quad, ThrusterPlumeStyle style) {
        return switch (quad.layer()) {
            case CORE, NOZZLE -> style.coreColorArgb();
            case GLOW, AGGREGATE -> style.glowColorArgb(quad.impaired());
        };
    }

    /** Every layer fades with the authoritative magnitude the store already faded for us. */
    private static double alphaScaleFor(ThrusterPlumeGeometry.Quad quad, ThrusterPlumeStyle style) {
        return switch (quad.layer()) {
            case CORE, NOZZLE -> quad.intensity() * style.coreAlphaScale();
            case GLOW, AGGREGATE -> quad.intensity() * style.glowAlphaScale();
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
