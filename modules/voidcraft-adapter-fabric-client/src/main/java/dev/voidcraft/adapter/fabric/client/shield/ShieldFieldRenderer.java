package dev.voidcraft.adapter.fabric.client.shield;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.vs.client.shield.ShieldRippleGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldRippleLayers;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws the localized exterior shield ripples for every ship a client can currently see them on.
 *
 * <p><b>Localized, never a bubble.</b> Each effect is one patch on one region's face, positioned
 * from a server-committed ship-local anchor. There is no geometry here that encloses a ship, and
 * there cannot be: the only shape this class knows how to emit is
 * {@link ShieldRippleGeometry.Patch}, which is built from a single face's two tangents and bowed
 * along that face's own normal.
 *
 * <p><b>Layered</b> (Issue #150, extended by the shield presentation upgrade). A patch is drawn back
 * to front in one buffer: a soft glow flat on the face, the lit <i>shell</i> of lattice over the
 * struck section fading to nothing at its rim, a trailing ring, the bowed leading band, and the
 * white-hot impact core at the top of the dome — each tinted by the colour and alpha presentation
 * already resolved for it, so this class decides nothing about intensity or accessibility. The band,
 * the rings, the shell and the two squares sample one white atlas,
 * {@link ShieldFieldAtlas}: a hexagonal lattice laid over the face's cap disc so the expanding
 * band reveals a fixed, welded field texture, and a soft disc for the core and glow. No shader
 * mod, no resource pack: the atlas ships in the mod jar and the shader is vanilla's own
 * position-texture-colour program.
 *
 * <p><b>Bounded.</b> The work per frame is one patch per live effect, and
 * {@link ShieldImpactEffects} caps those at six per ship and twenty-four in total, coalescing
 * repeat hits on a region instead of stacking them. A ship's block count, region count, and hit
 * rate do not appear in the cost. The bow needed radial rows, and the rows were paid for out of
 * the segment count rather than the caps: {@link #SEGMENTS} dropped from 32 to 15 so that
 * {@link ShieldRippleGeometry#verticesPerPatch} with two rows plus the two squares is exactly the
 * 128 vertices the flat annulus cost, which {@code ShieldImpactRenderBenchmarkTest} pins.
 *
 * <p>Runs after translucent geometry with depth writes disabled, so a patch blends over the hull
 * it hugs and over other patches without ordering artefacts, and never occludes the ship.
 */
public final class ShieldFieldRenderer {

    /** The one atlas every layer samples. */
    private static final ResourceLocation TEXTURE =
            new ResourceLocation("voidcraft", ShieldFieldAtlas.TEXTURE_PATH);

    /** How far outside the face plane the patch is lifted, in metres, to avoid z-fighting. */
    private static final double SURFACE_OFFSET_METRES = 0.08;

    /**
     * Ring segments per band. Fixed, so per-effect vertex cost is a constant; package-private so
     * the benchmark budgets with the real value rather than a copy. Twenty since the presentation
     * upgrade widened the patch: at a nine-metre cap fifteen segments showed the band's leading
     * edge as a polygon.
     */
    static final int SEGMENTS = 20;

    /** The trailing ring's brightness relative to the leading band's. */
    private static final float TRAIL_ALPHA = 0.5f;

    /**
     * The soft glow square under the lattice, relative to the shell's own brightness: enough to
     * bloom the section, little enough that the lattice still reads on top of it.
     */
    private static final float GLOW_UNDER_SHELL_ALPHA = 0.45f;

    /**
     * Alpha at the band's trailing (inner) edge relative to its leading edge, so the band reads
     * as a wavefront spreading from the impact rather than as a plate growing on the hull.
     */
    private static final float TRAILING_EDGE_ALPHA = 0.15f;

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

        // Geometry first, drawing second, for the early return rather than for safety: a ship
        // can be absent from the client for a frame — mid load, or the impact packet beat its
        // spawn — so the set of patches that will actually be emitted is not known until every
        // transform has been resolved. (On 1.20.1 an empty begin()/end() pair is a clean no-op,
        // as WeaponBeamRenderer records; nothing below depends on the buffer being non-empty.)
        //
        // Every coordinate is built relative to the camera, in double, before anything is cast to
        // float for the vertex buffer: see ShieldRippleGeometry#build's viewpoint parameter.
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        List<Prepared> patches = new ArrayList<>();
        for (ShieldImpactEffects.ShipRipples ship : byShip) {
            Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(
                    context.world(), ship.shipId());
            if (shipToWorld.isEmpty()) {
                // Skipped for this frame only. Dropping the ship's effects outright would lose a
                // real ripple during a client-side ship load, and the cost of keeping them is one
                // hash lookup per frame until they expire on their own inside the tuned lifetime
                // and its glow tail.
                continue;
            }
            for (ShieldRippleSpec spec : ship.ripples()) {
                patches.add(new Prepared(
                        ShieldRippleGeometry.build(
                                shipToWorld.get(), spec, SURFACE_OFFSET_METRES, SEGMENTS,
                                viewpoint),
                        spec));
            }
        }
        if (patches.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            // Additive, as the beam renderer's is: a shield is emitted light, so it only ever adds
            // to what is behind it. That is what makes the lattice glow over dark plating and the
            // core read as white-hot where it sits on its own band, without a shader.
            RenderSystem.blendFunc(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, TEXTURE);
            // The shader multiplies by the colour modulator; an earlier hook in this same event
            // may have left a tint, and the vertex colour here is the whole colour decision.
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            // One buffer for every patch this frame: quads rather than a strip per band, so a
            // client watching several ships trade fire still issues a single draw call.
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            try {
                for (Prepared patch : patches) {
                    appendPatch(buffer, pose, patch.patch(), patch.spec());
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
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** One patch's camera-relative geometry and the spec whose colours and layers it draws. */
    private record Prepared(ShieldRippleGeometry.Patch patch, ShieldRippleSpec spec) {
    }

    /**
     * Glow, then band, then core: back to front on the dome, so with depth writes off the order
     * in the buffer is the order on screen.
     */
    private static void appendPatch(
            BufferBuilder buffer, Matrix4f pose, ShieldRippleGeometry.Patch patch,
            ShieldRippleSpec spec) {
        ShieldRippleLayers layers = spec.layers();
        // A layer at intensity zero is skipped outright rather than drawn at the palette's alpha
        // floor: the floor exists so a damped effect stays visible, not so a finished one does.
        if (layers.glowIntensity() > 0.0) {
            appendSquare(buffer, pose, patch.glow(),
                    scaleAlpha(layers.glowColorArgb(), GLOW_UNDER_SHELL_ALPHA));
            appendShell(buffer, pose, patch.shell(), patch.segments(), layers.glowColorArgb());
        }
        if (spec.intensity() > 0.0) {
            appendRings(buffer, pose, patch.trail(), patch.segments(),
                    scaleAlpha(spec.colorArgb(), TRAIL_ALPHA));
            appendBand(buffer, pose, patch, spec.colorArgb());
        }
        if (layers.coreIntensity() > 0.0) {
            appendSquare(buffer, pose, patch.core(), layers.coreColorArgb());
        }
    }

    /**
     * The lit section of lattice: brightest at the anchor and fading to nothing at its rim, so the
     * section reads as field lighting up around the hit rather than as a disc with an edge.
     */
    private static void appendShell(
            BufferBuilder buffer, Matrix4f pose, ShieldRippleGeometry.Rings shell, int segments, int argb) {
        float alpha = alphaOf(argb);
        float red = redOf(argb);
        float green = greenOf(argb);
        float blue = blueOf(argb);
        double outer = shell.radii()[shell.count() - 1];
        for (int row = 0; row < shell.count() - 1; row++) {
            float innerAlpha = alpha * shellFalloff(shell.radii()[row], outer);
            float outerAlpha = alpha * shellFalloff(shell.radii()[row + 1], outer);
            for (int i = 0; i < segments; i++) {
                shellVertex(buffer, pose, shell, row, i, red, green, blue, innerAlpha);
                shellVertex(buffer, pose, shell, row + 1, i, red, green, blue, outerAlpha);
                shellVertex(buffer, pose, shell, row + 1, i + 1, red, green, blue, outerAlpha);
                shellVertex(buffer, pose, shell, row, i + 1, red, green, blue, innerAlpha);
            }
        }
    }

    /** One minus the square of the normalised radius: full at the anchor, zero at the rim. */
    private static float shellFalloff(double radius, double outer) {
        if (outer <= 0.0) {
            return 0.0f;
        }
        double normalised = Math.min(1.0, radius / outer);
        return (float) (1.0 - normalised * normalised);
    }

    /** A second band's rows, faded from its leading edge to its trailing one like the band itself. */
    private static void appendRings(
            BufferBuilder buffer, Matrix4f pose, ShieldRippleGeometry.Rings rings, int segments, int argb) {
        float alpha = alphaOf(argb);
        float red = redOf(argb);
        float green = greenOf(argb);
        float blue = blueOf(argb);
        int rows = rings.count() - 1;
        for (int row = 0; row < rows; row++) {
            float innerAlpha = alpha * edgeAlpha(row, rows);
            float outerAlpha = alpha * edgeAlpha(row + 1, rows);
            for (int i = 0; i < segments; i++) {
                shellVertex(buffer, pose, rings, row, i, red, green, blue, innerAlpha);
                shellVertex(buffer, pose, rings, row + 1, i, red, green, blue, outerAlpha);
                shellVertex(buffer, pose, rings, row + 1, i + 1, red, green, blue, outerAlpha);
                shellVertex(buffer, pose, rings, row, i + 1, red, green, blue, innerAlpha);
            }
        }
    }

    private static void shellVertex(
            BufferBuilder buffer,
            Matrix4f pose,
            ShieldRippleGeometry.Rings rings,
            int ring,
            int index,
            float red,
            float green,
            float blue,
            float alpha) {
        vertex(buffer, pose,
                rings.x(ring, index), rings.y(ring, index), rings.z(ring, index),
                ShieldFieldAtlas.u(rings.fieldS(ring, index)),
                ShieldFieldAtlas.latticeV(rings.fieldT(ring, index)),
                red, green, blue, alpha);
    }

    /** The same colour with its alpha multiplied, for a layer drawn dimmer than its source. */
    private static int scaleAlpha(int argb, float factor) {
        int alpha = Math.round(((argb >>> 24) & 0xFF) * Math.max(0.0f, Math.min(1.0f, factor)));
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }

    private static void appendBand(
            BufferBuilder buffer, Matrix4f pose, ShieldRippleGeometry.Patch patch, int argb) {
        float alpha = alphaOf(argb);
        float red = redOf(argb);
        float green = greenOf(argb);
        float blue = blueOf(argb);
        int rows = patch.rings() - 1;
        for (int row = 0; row < rows; row++) {
            int inner = row;
            int outer = row + 1;
            // The leading edge is brightest and the trailing edge faintest, interpolated across
            // the rows, so the bow carries the same wavefront gradient the flat band had.
            float innerAlpha = alpha * edgeAlpha(inner, rows);
            float outerAlpha = alpha * edgeAlpha(outer, rows);
            for (int i = 0; i < patch.segments(); i++) {
                int next = i + 1;
                ringVertex(buffer, pose, patch, inner, i, red, green, blue, innerAlpha);
                ringVertex(buffer, pose, patch, outer, i, red, green, blue, outerAlpha);
                ringVertex(buffer, pose, patch, outer, next, red, green, blue, outerAlpha);
                ringVertex(buffer, pose, patch, inner, next, red, green, blue, innerAlpha);
            }
        }
    }

    private static float edgeAlpha(int ring, int rows) {
        return TRAILING_EDGE_ALPHA + (1.0f - TRAILING_EDGE_ALPHA) * ring / rows;
    }

    private static void ringVertex(
            BufferBuilder buffer,
            Matrix4f pose,
            ShieldRippleGeometry.Patch patch,
            int ring,
            int index,
            float red,
            float green,
            float blue,
            float alpha) {
        vertex(buffer, pose,
                patch.x(ring, index), patch.y(ring, index), patch.z(ring, index),
                ShieldFieldAtlas.u(patch.fieldS(ring, index)),
                ShieldFieldAtlas.latticeV(patch.fieldT(ring, index)),
                red, green, blue, alpha);
    }

    private static void appendSquare(
            BufferBuilder buffer, Matrix4f pose, ShieldRippleGeometry.Square square, int argb) {
        float alpha = alphaOf(argb);
        float red = redOf(argb);
        float green = greenOf(argb);
        float blue = blueOf(argb);
        for (int corner = 0; corner < 4; corner++) {
            vertex(buffer, pose,
                    square.x(corner), square.y(corner), square.z(corner),
                    ShieldFieldAtlas.discU(corner), ShieldFieldAtlas.discV(corner),
                    red, green, blue, alpha);
        }
    }

    private static void vertex(
            BufferBuilder buffer,
            Matrix4f pose,
            double x,
            double y,
            double z,
            float u,
            float v,
            float red,
            float green,
            float blue,
            float alpha) {
        buffer.vertex(pose, (float) x, (float) y, (float) z)
                .uv(u, v)
                .color(red, green, blue, alpha)
                .endVertex();
    }

    private static float alphaOf(int argb) {
        return ((argb >>> 24) & 0xFF) / 255.0f;
    }

    private static float redOf(int argb) {
        return ((argb >> 16) & 0xFF) / 255.0f;
    }

    private static float greenOf(int argb) {
        return ((argb >> 8) & 0xFF) / 255.0f;
    }

    private static float blueOf(int argb) {
        return (argb & 0xFF) / 255.0f;
    }

    private static double clampUnit(float value) {
        if (!Float.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
