package dev.voidcraft.adapter.fabric.client.shield;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.vs.client.shield.ShieldRippleGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldRippleSpec;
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
 * Draws the localized exterior shield ripples for every ship a client can currently see them on.
 *
 * <p><b>Localized, never a bubble.</b> Each effect is one flat annulus on one region's face,
 * positioned from a server-committed ship-local anchor. There is no geometry here that encloses a
 * ship, and there cannot be: the only shape this class knows how to emit is
 * {@link ShieldRippleGeometry.Band}, which is built from a single face's two tangents.
 *
 * <p><b>Bounded.</b> The work per frame is one band per live effect, and
 * {@link ShieldImpactEffects} caps those at six per ship and twenty-four in total, coalescing
 * repeat hits on a region instead of stacking them. A ship's block count, region count, and hit
 * rate do not appear in the cost.
 *
 * <p>Runs after translucent geometry with depth writes disabled, so a ripple blends over the hull
 * it hugs and over other ripples without ordering artefacts, and never occludes the ship.
 */
public final class ShieldFieldRenderer {

    /** How far outside the face plane the band is lifted, in metres, to avoid z-fighting. */
    private static final double SURFACE_OFFSET_METRES = 0.08;

    /** Ring segments per band. Fixed, so per-effect vertex cost is a constant. */
    private static final int SEGMENTS = 32;

    private ShieldFieldRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ShieldFieldRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        List<ShieldImpactEffects.ShipRipples> byShip = ShieldImpactClientState.effects()
                .ripples(ShieldImpactClientState.tick(), clampUnit(context.tickDelta()));
        if (byShip.isEmpty()) {
            return;
        }

        // Geometry first, drawing second. A ship can be absent from the client for a frame — mid
        // load, or the impact packet beat its spawn — so the set of bands that will actually be
        // emitted is not known until every transform has been resolved, and beginning a buffer
        // that then receives no vertices is an IllegalStateException out of the render loop.
        //
        // Every coordinate is built relative to the camera, in double, before anything is cast to
        // float for the vertex buffer: see ShieldRippleGeometry#build's viewpoint parameter.
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        List<Prepared> bands = new ArrayList<>();
        for (ShieldImpactEffects.ShipRipples ship : byShip) {
            Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(
                    context.world(), ship.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only. Dropping the ship's effects outright would lose a
                // real ripple during a client-side ship load, and the cost of keeping them is one
                // hash lookup per frame until they expire on their own inside the tuned lifetime.
                continue;
            }
            for (ShieldRippleSpec spec : ship.ripples()) {
                bands.add(new Prepared(
                        ShieldRippleGeometry.build(
                                shipToWorld.get(), spec, SURFACE_OFFSET_METRES, SEGMENTS,
                                viewpoint),
                        spec.colorArgb()));
            }
        }
        if (bands.isEmpty()) {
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
            // One buffer for every band this frame: quads rather than a strip per band, so a
            // client watching several ships trade fire still issues a single draw call.
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (Prepared band : bands) {
                    appendBand(buffer, pose, band.band(), band.colorArgb());
                }
            } finally {
                tesselator.end();
            }
        } finally {
            // Split from the buffer's own finally: a throwing end() must not be able to leave the
            // depth mask off, culling disabled, or the pose stack unbalanced for the rest of the
            // frame — an unbalanced pose stack surfaces later as a crash with no trace of this.
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** One band's camera-relative geometry and the colour presentation already resolved for it. */
    private record Prepared(ShieldRippleGeometry.Band band, int colorArgb) {
    }

    private static void appendBand(
            BufferBuilder buffer, Matrix4f pose, ShieldRippleGeometry.Band band, int argb) {
        float alpha = ((argb >>> 24) & 0xFF) / 255.0f;
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        // The inner edge fades out so the band reads as a wavefront spreading from the impact
        // rather than as a flat plate growing on the hull.
        float innerAlpha = alpha * 0.15f;
        for (int i = 0; i < band.segments(); i++) {
            int next = i + 1;
            vertex(buffer, pose, band.innerX(i), band.innerY(i), band.innerZ(i),
                    red, green, blue, innerAlpha);
            vertex(buffer, pose, band.outerX(i), band.outerY(i), band.outerZ(i),
                    red, green, blue, alpha);
            vertex(buffer, pose, band.outerX(next), band.outerY(next), band.outerZ(next),
                    red, green, blue, alpha);
            vertex(buffer, pose, band.innerX(next), band.innerY(next), band.innerZ(next),
                    red, green, blue, innerAlpha);
        }
    }

    private static void vertex(
            BufferBuilder buffer,
            Matrix4f pose,
            double x,
            double y,
            double z,
            float red,
            float green,
            float blue,
            float alpha) {
        buffer.vertex(pose, (float) x, (float) y, (float) z)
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
