package dev.voidcraft.adapter.fabric.client.weapon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.weapon.WeaponTracerGeometry;
import dev.voidcraft.client.weapon.WeaponTracerEffects;
import dev.voidcraft.model.weapon.WeaponKind;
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
 * Draws every live beam tracer a client can currently see, mirroring {@code ShieldFieldRenderer}'s
 * technique exactly: bounded per-frame work (one ribbon per live tracer, capped by
 * {@code WeaponTracerEffects}), geometry resolved before any buffer begins so a ship absent for one
 * frame simply contributes nothing rather than an empty {@code begin()}/{@code end()}, and depth
 * writes disabled so a tracer blends over the hull it crosses without ordering artefacts.
 */
public final class WeaponBeamRenderer {

    /** Half the beam ribbon's width, in metres, for a turreted beam mount. */
    private static final double BEAM_HALF_WIDTH_METRES = 0.06;

    /** Half the beam ribbon's width, in metres, for a fixed-axis spinal mount — visibly heavier. */
    private static final double SPINAL_HALF_WIDTH_METRES = 0.18;

    /** Packed ARGB for a beam mount's tracer: bright cyan-white. */
    private static final int BEAM_COLOR_ARGB = 0xFFAEEFFF;

    /** Packed ARGB for a spinal mount's tracer: hot orange. */
    private static final int SPINAL_COLOR_ARGB = 0xFFFFA23C;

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
        List<Prepared> ribbons = new ArrayList<>();
        for (WeaponTracerEffects.Tracer tracer : tracers) {
            Optional<Matrix4dc> shipToWorld =
                    VsClientShipTransforms.renderShipToWorld(context.world(), tracer.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only, matching ShieldFieldRenderer: a ship absent for one
                // frame during a client-side load loses nothing, since the tracer keeps expiring on
                // its own tuned lifetime regardless.
                continue;
            }
            WeaponKind kind = weaponKindOf(tracer.weaponKindOrdinal());
            double halfWidth = kind == WeaponKind.SPINAL
                    ? SPINAL_HALF_WIDTH_METRES : BEAM_HALF_WIDTH_METRES;
            int color = kind == WeaponKind.SPINAL ? SPINAL_COLOR_ARGB : BEAM_COLOR_ARGB;
            WeaponTracerGeometry.Tracer ribbon = WeaponTracerGeometry.build(
                    shipToWorld.get(), tracer.origin(), tracer.endpoint(), halfWidth, viewpoint);
            double alpha = tracer.remainingFraction(tick, partialTick);
            if (alpha <= 0.0) {
                continue;
            }
            ribbons.add(new Prepared(ribbon, color, alpha));
        }
        if (ribbons.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (Prepared ribbon : ribbons) {
                    appendRibbon(buffer, pose, ribbon.tracer(), ribbon.colorArgb(), ribbon.alpha());
                }
            } finally {
                tesselator.end();
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    private static WeaponKind weaponKindOf(int ordinal) {
        WeaponKind[] values = WeaponKind.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return WeaponKind.BEAM;
        }
        return values[ordinal];
    }

    private record Prepared(WeaponTracerGeometry.Tracer tracer, int colorArgb, double alpha) {
    }

    private static void appendRibbon(
            BufferBuilder buffer, Matrix4f pose, WeaponTracerGeometry.Tracer tracer, int argb,
            double alphaScale) {
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float alpha = (float) (((argb >>> 24) & 0xFF) / 255.0 * alphaScale);
        vertex(buffer, pose, tracer.originLeft(), red, green, blue, alpha);
        vertex(buffer, pose, tracer.originRight(), red, green, blue, alpha);
        vertex(buffer, pose, tracer.endpointRight(), red, green, blue, alpha);
        vertex(buffer, pose, tracer.endpointLeft(), red, green, blue, alpha);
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
