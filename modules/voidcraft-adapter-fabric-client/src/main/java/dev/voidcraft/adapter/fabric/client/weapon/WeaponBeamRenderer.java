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
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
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
 * far away each discharge is, and which vertices that puts in the buffer. Even the per-layer colour
 * and fade come from {@link WeaponTracerGeometry.Layer}, so the one presentational decision distance
 * makes — that a far-field ribbon keeps the firing kind's colour rather than the core's white — sits
 * where a test can read it.
 *
 * <p>Issue #187 added two more things this class decides. It reads the frame's own projection
 * matrix and framebuffer height into a {@link WeaponTracerGeometry.ScreenSpaceFloor}, so a far-field
 * ribbon widens with range instead of thinning to sub-pixel; see that record for why the floor costs
 * no more fill than the near-field discharge already does. And it draws the two flash billboards in
 * a second pass, sampling {@link WeaponFlashAtlas}'s soft radial texture instead of the ribbons'
 * flat {@code POSITION_COLOR}, which is what gives a flash a soft edge at close range rather than a
 * textured square's visible corners — the ribbons keep {@code POSITION_COLOR}, since a ribbon has no
 * edge for a falloff to soften.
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

    /** The one texture both flash billboards sample. */
    private static final ResourceLocation FLASH_TEXTURE =
            new ResourceLocation("voidcraft", WeaponFlashAtlas.TEXTURE_PATH);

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
        WeaponTracerGeometry.ScreenSpaceFloor screenSpaceFloor = screenSpaceFloor(context);
        List<Prepared> prepared = new ArrayList<>();
        boolean anyFlashQuads = false;
        for (WeaponTracerEffects.Tracer tracer : tracers) {
            double beamAlpha = tracer.beamBrightness(tick, partialTick);
            if (beamAlpha <= 0.0) {
                continue;
            }
            Optional<WeaponTracerGeometry.Layered> resolved = geometryOf(context, tracer, viewpoint, screenSpaceFloor);
            if (resolved.isEmpty()) {
                // Skipped for this frame only, matching ShieldFieldRenderer: a ship absent for one
                // frame during a client-side load loses nothing, since the tracer keeps expiring on
                // its own tuned lifetime regardless.
                continue;
            }
            WeaponTracerStyle style = WeaponTracerStyle.forOrdinal(tracer.weaponKindOrdinal());
            WeaponTracerGeometry.Layered geometry = resolved.get();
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
            Prepared discharge = Prepared.of(
                    geometry.quads(detail, tracer.hit()), style, beamAlpha,
                    tracer.flashRemainingFraction(tick, partialTick));
            prepared.add(discharge);
            anyFlashQuads = anyFlashQuads || !discharge.flashQuads().isEmpty();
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
            // hotter where it sits inside its own glow, without a shader, and what keeps a flash
            // reading as a bloom of light rather than a textured decal once it is textured too.
            RenderSystem.blendFunc(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            renderRibbons(tesselator, pose, prepared);
            if (anyFlashQuads) {
                renderFlashes(tesselator, pose, prepared);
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
     * One tracer's geometry: through the firing ship's own render transform when this client is
     * rendering that ship, so the beam stays welded to a moving hull; otherwise through the identity
     * from the world-space span the server resolved the shot at (ADR-0064), which is how a shot from a
     * ship beyond the range this client is sent ships at is still drawn. Both are the one committed
     * geometry; empty only when the ship is not rendered and no span was sent.
     */
    static Optional<WeaponTracerGeometry.Layered> geometryOf(
            WorldRenderContext context, WeaponTracerEffects.Tracer tracer, Vector3d viewpoint,
            WeaponTracerGeometry.ScreenSpaceFloor screenSpaceFloor) {
        WeaponTracerStyle style = WeaponTracerStyle.forOrdinal(tracer.weaponKindOrdinal());
        Optional<Matrix4dc> shipToWorld =
                VsClientShipTransforms.renderShipToWorld(context.world(), tracer.shipId());
        if (shipToWorld.isPresent()) {
            return Optional.of(WeaponTracerGeometry.buildLayered(
                    shipToWorld.get(), tracer.origin(), tracer.endpoint(), style, viewpoint, screenSpaceFloor));
        }
        return tracer.worldSpan().map(span -> WeaponTracerGeometry.buildLayered(
                new org.joml.Matrix4d(),
                new dev.voidcraft.model.space.ModelPoint(span.origin().x(), span.origin().y(), span.origin().z()),
                new dev.voidcraft.model.space.ModelPoint(
                        span.endpoint().x(), span.endpoint().y(), span.endpoint().z()),
                style, viewpoint, screenSpaceFloor));
    }

    /**
     * The camera parameters {@link WeaponTracerGeometry.ScreenSpaceFloor} needs, read straight from
     * this frame rather than from a settings FOV, so a zoom effect or any other FOV change is
     * already accounted for. The height is the viewport this pass is drawing into, not the window:
     * inside the main viewscreen's 512-by-288 pass the window's height made every floor about four
     * times too thin (ADR-0064). {@code null} — drawing the far-field ribbon at exactly its unwidened
     * width, as before Issue #187 — only if either reading is degenerate, which a real frame never
     * produces; the check exists so a pathological one cannot throw out of the render thread instead
     * of just drawing a thinner ribbon.
     */
    private static WeaponTracerGeometry.ScreenSpaceFloor screenSpaceFloor(WorldRenderContext context) {
        double verticalProjectionScale = context.projectionMatrix().m11();
        int viewportHeightPixels = com.mojang.blaze3d.platform.GlStateManager.Viewport.height();
        if (viewportHeightPixels <= 0) {
            viewportHeightPixels = Minecraft.getInstance().getWindow().getHeight();
        }
        if (!Double.isFinite(verticalProjectionScale) || verticalProjectionScale <= 0.0
                || viewportHeightPixels <= 0) {
            return null;
        }
        return new WeaponTracerGeometry.ScreenSpaceFloor(
                verticalProjectionScale, viewportHeightPixels,
                WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS);
    }

    /**
     * One discharge's quads, already split into the ribbon and flash draw calls, and the clocks
     * that fade them. Partitioned once here rather than by each render pass re-filtering the same
     * quad list, since every quad belongs to exactly one of the two passes.
     */
    private record Prepared(
            List<WeaponTracerGeometry.Quad> ribbonQuads,
            List<WeaponTracerGeometry.Quad> flashQuads,
            WeaponTracerStyle style,
            double beamAlpha,
            double flashAlpha) {

        static Prepared of(
                List<WeaponTracerGeometry.Quad> quads, WeaponTracerStyle style, double beamAlpha,
                double flashAlpha) {
            List<WeaponTracerGeometry.Quad> ribbons = new ArrayList<>(quads.size());
            List<WeaponTracerGeometry.Quad> flashes = new ArrayList<>(2);
            for (WeaponTracerGeometry.Quad quad : quads) {
                (isFlash(quad) ? flashes : ribbons).add(quad);
            }
            return new Prepared(ribbons, flashes, style, beamAlpha, flashAlpha);
        }

        private static boolean isFlash(WeaponTracerGeometry.Quad quad) {
            return quad.layer() == WeaponTracerGeometry.Layer.MUZZLE_FLASH
                    || quad.layer() == WeaponTracerGeometry.Layer.IMPACT_FLASH;
        }
    }

    /**
     * The halo, glow, hot core and far-field ribbon: vertex colour, no texture. The halo and glow
     * are feathered halves, so the vertex alpha does the soft edge a texture would otherwise need.
     */
    private static void renderRibbons(Tesselator tesselator, Matrix4f pose, List<Prepared> prepared) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (Prepared discharge : prepared) {
                for (WeaponTracerGeometry.Quad quad : discharge.ribbonQuads()) {
                    appendColorQuad(buffer, pose, quad, discharge);
                }
            }
        } finally {
            tesselator.end();
        }
    }

    /**
     * The muzzle and impact flashes, sampling {@link WeaponFlashAtlas}'s soft radial falloff so
     * neither reads as a hard-edged square at close range (Issue #187). A separate pass and buffer
     * from {@link #renderRibbons}, because a ribbon has no billboard corners to map a texture onto
     * and {@code POSITION_COLOR} and {@code POSITION_TEX_COLOR} cannot share one buffer.
     */
    private static void renderFlashes(Tesselator tesselator, Matrix4f pose, List<Prepared> prepared) {
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, FLASH_TEXTURE);
        // The shader multiplies by the colour modulator; the vertex colour below is the whole
        // colour and fade decision, mirroring ShieldFieldRenderer.
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        try {
            for (Prepared discharge : prepared) {
                for (WeaponTracerGeometry.Quad quad : discharge.flashQuads()) {
                    appendTexturedQuad(buffer, pose, quad, discharge);
                }
            }
        } finally {
            tesselator.end();
        }
    }

    private static void appendColorQuad(
            BufferBuilder buffer, Matrix4f pose, WeaponTracerGeometry.Quad quad, Prepared discharge) {
        float[] rgba = rgba(quad, discharge);
        if (rgba == null) {
            return;
        }
        // A feathered half-ribbon fades from the beam's centreline (a, b) to nothing at its outer
        // edge (c, d): the soft edge that makes a glow and a halo read as light.
        float[] edge = quad.feathered() ? new float[] {rgba[0], rgba[1], rgba[2], 0.0f} : rgba;
        vertex(buffer, pose, quad.a(), rgba);
        vertex(buffer, pose, quad.b(), rgba);
        vertex(buffer, pose, quad.c(), edge);
        vertex(buffer, pose, quad.d(), edge);
    }

    private static void appendTexturedQuad(
            BufferBuilder buffer, Matrix4f pose, WeaponTracerGeometry.Quad quad, Prepared discharge) {
        float[] rgba = rgba(quad, discharge);
        if (rgba == null) {
            return;
        }
        // A(0), b(1), c(2), d(3): the billboard corner order WeaponTracerGeometry.Layered wound the
        // quad in, bottomLeft/topLeft/topRight/bottomRight, which WeaponFlashAtlas maps directly.
        texturedVertex(buffer, pose, quad.a(), WeaponFlashAtlas.u(0), WeaponFlashAtlas.v(0), rgba);
        texturedVertex(buffer, pose, quad.b(), WeaponFlashAtlas.u(1), WeaponFlashAtlas.v(1), rgba);
        texturedVertex(buffer, pose, quad.c(), WeaponFlashAtlas.u(2), WeaponFlashAtlas.v(2), rgba);
        texturedVertex(buffer, pose, quad.d(), WeaponFlashAtlas.u(3), WeaponFlashAtlas.v(3), rgba);
    }

    /** This quad's {@code [red, green, blue, alpha]}, or {@code null} if it has faded to nothing. */
    private static float[] rgba(WeaponTracerGeometry.Quad quad, Prepared discharge) {
        WeaponTracerGeometry.Layer layer = quad.layer();
        int argb = layer.colorArgb(discharge.style());
        // The ribbons fade on the beam's clock; the two flashes on their own shorter one.
        double clock = layer.fadesOnTheFlashClock() ? discharge.flashAlpha() : discharge.beamAlpha();
        double alphaScale = clock * layer.alphaScale(discharge.style());
        if (alphaScale <= 0.0) {
            return null;
        }
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float alpha = (float) (((argb >>> 24) & 0xFF) / 255.0 * alphaScale);
        return new float[] {red, green, blue, alpha};
    }

    private static void vertex(BufferBuilder buffer, Matrix4f pose, Vector3d point, float[] rgba) {
        buffer.vertex(pose, (float) point.x, (float) point.y, (float) point.z)
                .color(rgba[0], rgba[1], rgba[2], rgba[3])
                .endVertex();
    }

    private static void texturedVertex(
            BufferBuilder buffer, Matrix4f pose, Vector3d point, float u, float v, float[] rgba) {
        buffer.vertex(pose, (float) point.x, (float) point.y, (float) point.z)
                .uv(u, v)
                .color(rgba[0], rgba[1], rgba[2], rgba[3])
                .endVertex();
    }

    private static double clampUnit(float value) {
        if (!Float.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
