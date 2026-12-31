package dev.voidcraft.adapter.fabric.client.shield;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.ShieldBubbleGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongPredicate;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Draws every ship's shield bubble a client can currently see a live shield event on (ADR-0063 D10).
 *
 * <p><b>The bubble.</b> A ship's shield is the {@link ShieldBubbleShape} ellipsoid around its hull —
 * the same one the server meets shots at — and it is only ever seen lighting up: an absorbed hit
 * lights the part of it around where the shot met it, spreading part of the way round and fading,
 * with a flash at the point of impact; a collapse flickers the whole bubble in and out, then fades;
 * a recovery re-forms it from the face that came back; a strained face breathes a dim glow over
 * itself ({@link ShieldBubbleGeometry}). With no live event on a ship there is nothing to draw, and
 * every event is one the server committed, so the bubble never has a life of its own.
 *
 * <p><b>Plasma, or Legacy.</b> Plasma, the default, is drawn by {@link PlasmaShield} with its own shaders: this class
 * only chooses the ships. What follows is Legacy, which is also what is drawn when a Plasma shader does not load.
 *
 * <p><b>Two textures, vanilla's shader.</b> The bubble samples one periodic tile of glowing cloud and
 * veins ({@link #BUBBLE_TEXTURE_PATH}), tinted per vertex; the impact flash samples the soft disc of
 * {@link ShieldFieldAtlas}. No shader mod, no resource pack: both ship in the mod jar and the shader
 * is vanilla's own position-texture-colour program.
 *
 * <p><b>Bounded.</b> A Plasma bubble is one fixed mesh and at most {@link PlasmaEvents#MOST} events; a Legacy one is at
 * most {@link ShieldBubbleGeometry#MAX_QUADS} quads. Either is drawn for at most
 * {@link #MAX_BUBBLES_PER_FRAME} ships a frame, nearest first; a flare is
 * {@link ShieldBubbleGeometry#FLARE_QUADS} quads for each live hit, and {@link ShieldImpactEffects}
 * caps those at six a ship and twenty-four in total. Its shape is fitted to the client's own block
 * extent of the ship, one lookup, not a block walk. A ship's block count and hit rate do not appear
 * in the cost; {@code ShieldImpactRenderBenchmarkTest} pins it.
 *
 * <p>A ship resting on the ground — the scenarios' ice pads stand in for space — has part of her
 * bubble below the surface, and the ground would slice it flat. The renderer finds that ground with
 * a short probe under her keel, and the bubble fades out just above it instead
 * ({@link ShieldBubbleGeometry#build(Matrix4dc, ShieldBubbleShape, List, Vector3d, double)}).
 *
 * <p><b>Every hull draws her whole bubble</b>, the Cosco included. Until 2026-11-21 a hull whose bubble's
 * longest radius exceeded 300 m drew each hit as a small dome on her skin instead (ADR-0090 D7), because a
 * shot fired from inside her bubble was absorbed at her field box and lit the bubble beyond the ship that
 * fired. A shot from inside the bubble now reaches the hull ({@code ShieldBoundary}), so a lit patch is
 * always where the shot really met her field, and drawing it anywhere else put the animation on a
 * different layer from the shield (ADR-0064 Amendment 3).
 *
 * <p>Runs after translucent geometry with depth writes disabled and additive blending, so the bubble
 * adds light over the hull it encloses and over other bubbles without ordering artefacts, and never
 * occludes the ship.
 */
public final class ShieldFieldRenderer {

    /** The atlas whose soft disc the impact flash samples. */
    private static final ResourceLocation TEXTURE =
            new ResourceLocation("voidcraft", ShieldFieldAtlas.TEXTURE_PATH);

    /** Path under {@code assets/voidcraft/} of the bubble's periodic tile. */
    static final String BUBBLE_TEXTURE_PATH = "textures/effect/shield_bubble.png";

    /** The bubble's tile, repeated across the ellipsoid. */
    private static final ResourceLocation BUBBLE_TEXTURE = new ResourceLocation("voidcraft", BUBBLE_TEXTURE_PATH);

    /**
     * The most ships whose bubble is drawn in one frame. {@link ShieldImpactEffects} already caps
     * the ships with live effects; this bounds the heavier shell mesh separately, so a client
     * watching a fleet engagement pays for at most this many bubbles, nearest first.
     */
    static final int MAX_BUBBLES_PER_FRAME = 6;

    /** How far below a ship's keel the renderer looks for ground she is resting on, in blocks. */
    static final int GROUND_PROBE_DEPTH = 12;

    private ShieldFieldRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        ShieldPlasmaShaders.register();
        LightLayer.drawsLast(ShieldFieldRenderer::render);
    }

    /**
     * Takes every ship kept out of this client's frame (ADR-0148) out of the ships to draw, Plasma and Legacy alike,
     * and forgets her Plasma events: a hit still cooling would show where a cloaked ship is, and one held under the
     * cloak would play on when she is seen again. What the store still holds of her when she shows is drawn as new.
     *
     * @param lit the ships to draw, by id; changed in place
     * @param events the Plasma events
     * @param hidden whether a ship is kept out of the frame
     */
    static void dropHidden(Map<Long, ?> lit, PlasmaEvents events, LongPredicate hidden) {
        lit.keySet().removeIf(ship -> {
            if (!hidden.test(ship)) {
                return false;
            }
            events.forget(ship);
            return true;
        });
    }

    /** Limits decorative flare sources without removing any shield shell. */
    static int flareCount(int available, int remaining) {
        return Math.max(0, Math.min(available, remaining));
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Map<Long, List<ShieldBubbleSpec>> lit = new LinkedHashMap<>();
        for (ShieldImpactEffects.ShipRipples ship : ShieldImpactClientState.effects()
                .ripples(ShieldImpactClientState.tick(), clampUnit(context.tickDelta()))) {
            if (!ship.bubbles().isEmpty()) {
                lit.put(ship.shipId(), ship.bubbles());
            }
        }
        var settings = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get();
        boolean plasma = !settings.legacyShieldEffects() && ShieldPlasmaShaders.loaded();
        PlasmaEvents events = ShieldImpactClientState.plasma();
        double now = (ShieldImpactClientState.tick() + clampUnit(context.tickDelta())) / 20.0;
        if (plasma) {
            // A Plasma hit outlives the store's: it is still cooling when the store has let it go.
            events.forgetUnseen(now);
            events.ships().forEach(ship -> lit.putIfAbsent(ship, List.of()));
        }
        dropHidden(lit, events, VsShipHide::hides);
        if (lit.isEmpty()) {
            return;
        }

        // Every coordinate is built relative to the camera, in double, before anything is cast to
        // float for the vertex buffer, so a ship far from the world origin does not jitter.
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        Vector3f left = context.camera().getLeftVector();
        Vector3f upward = context.camera().getUpVector();
        Vector3d right = new Vector3d(-left.x(), -left.y(), -left.z());
        Vector3d up = new Vector3d(upward.x(), upward.y(), upward.z());
        List<Bubble> bubbles = new ArrayList<>();
        for (Map.Entry<Long, List<ShieldBubbleSpec>> ship : lit.entrySet()) {
            Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(
                    context.world(), ship.getKey());
            Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(context.world(), ship.getKey());
            if (shipToWorld.isEmpty() || extent.isEmpty()) {
                // Skipped for this frame only: a ship can be absent from the client for a frame —
                // mid load, or the impact packet beat its spawn — and its events expire on their own.
                continue;
            }
            ShieldBubbleShape shape = ShieldBubbleShape.around(
                    ShieldFieldGeometry.fittedTo(extent.get(), ShieldFieldGeometry.standard()));
            Vector3d centre = shipToWorld.get().transformPosition(
                    new Vector3d(shape.centre().x(), shape.centre().y(), shape.centre().z()));
            if (plasma) {
                events.observe(ship.getKey(), shape, ship.getValue(), now);
            }
            bubbles.add(new Bubble(ship.getKey(), ship.getValue(), shipToWorld.get(), shape,
                    centre.distanceSquared(viewpoint), groundUnder(context.world(), shipToWorld.get(), extent.get())));
        }
        bubbles.sort(Comparator.comparingDouble(Bubble::distanceSquared));
        List<Bubble> nearest = bubbles.subList(0, Math.min(MAX_BUBBLES_PER_FRAME, bubbles.size()));
        if (nearest.isEmpty()) {
            return;
        }
        drawBubbles(context, viewpoint, right, up, nearest, plasma, events, now);
    }

    static void drawBubbles(WorldRenderContext context, Vector3d viewpoint, Vector3d right, Vector3d up,
            List<Bubble> nearest, boolean plasma, PlasmaEvents events, double now) {
        var settings = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get();
        int flareRemaining = settings.profile().targets().shieldEffects();
        if (plasma && plasma(context, viewpoint, nearest, flareRemaining, events, now)) {
            return;
        }
        List<ShieldBubbleGeometry.Vertex> shells = new ArrayList<>();
        List<ShieldBubbleGeometry.Vertex> flares = new ArrayList<>();
        for (Bubble bubble : nearest) {
            shells.addAll(ShieldBubbleGeometry.build(
                    bubble.shipToWorld(), bubble.shape(), bubble.specs(), viewpoint, bubble.ground()));
            if (flareRemaining > 0) {
                var batch = ShieldBubbleGeometry.flares(bubble.shipToWorld(), bubble.shape(),
                        bubble.specs(), viewpoint, right, up, bubble.ground(), flareRemaining);
                flares.addAll(batch.vertices());
                flareRemaining -= batch.sources();
            }
        }
        if (shells.isEmpty() && flares.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            // Additive, as the beam renderer's is: a shield is emitted light, so it only ever adds
            // to what is behind it. That is what makes the field glow over dark plating and the
            // flash read as white-hot, without a shader.
            RenderSystem.blendFunc(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            // The shader multiplies by the colour modulator; an earlier hook in this same event
            // may have left a tint, and the vertex colour here is the whole colour decision.
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            draw(pose, BUBBLE_TEXTURE, shells, false);
            draw(pose, TEXTURE, flares, true);
        } finally {
            // A throwing end() must not be able to leave the depth mask off, culling disabled, or
            // the pose stack unbalanced for the rest of the frame.
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** Draws the bubbles as Plasma; false when it cannot, and Legacy is to be drawn. */
    private static boolean plasma(WorldRenderContext context, Vector3d viewpoint, List<Bubble> nearest, int flashes,
            PlasmaEvents events, double now) {
        var viewer = dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder.get();
        boolean still = viewer.motionReduced();
        // The clock wraps after 50 minutes, so that the noise keeps its precision in an old world.
        float seconds = still ? 0.0f
                : (float) ((context.world().getGameTime() % 60_000L + clampUnit(context.tickDelta())) / 20.0);
        List<PlasmaShield.Bubble> lit = new ArrayList<>(nearest.size());
        for (Bubble bubble : nearest) {
            List<Matrix4f> hits = events.live(bubble.ship(), now);
            if (!hits.isEmpty()) {
                lit.add(new PlasmaShield.Bubble(bubble.shipToWorld(), bubble.shape(), hits, bubble.ground()));
            }
        }
        if (lit.isEmpty()) {
            return true;
        }
        try {
            return PlasmaShield.draw(context.matrixStack().last().pose(), viewpoint, lit,
                    new PlasmaShield.Style(seconds, still, still || viewer.flashReduced(), flashes));
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * One ship's bubble this frame, how far it is from the camera, for choosing the nearest, and the
     * ground under her, if she is resting on any.
     */
    record Bubble(
            long ship, List<ShieldBubbleSpec> specs, Matrix4dc shipToWorld, ShieldBubbleShape shape,
            double distanceSquared, double ground) {
    }

    /**
     * The top of the ground a ship is resting on, world y: the highest solid block found straight
     * below five points of her keel — its middle and near its four corners — within
     * {@link #GROUND_PROBE_DEPTH}. The world under a Valkyrien Skies ship holds only terrain; her own
     * blocks live in the shipyard. At most sixty block reads, and none for a ship with open air
     * under her keel for the whole depth, which is {@link ShieldBubbleGeometry#NO_GROUND}.
     */
    private static double groundUnder(ClientLevel level, Matrix4dc shipToWorld, BlockRegion extent) {
        double keel = extent.min().y();
        double midX = (extent.min().x() + extent.max().x() + 1) / 2.0;
        double midZ = (extent.min().z() + extent.max().z() + 1) / 2.0;
        double[][] points = {
            {midX, midZ},
            {extent.min().x() + 1.5, extent.min().z() + 1.5}, {extent.max().x() - 0.5, extent.min().z() + 1.5},
            {extent.min().x() + 1.5, extent.max().z() - 0.5}, {extent.max().x() - 0.5, extent.max().z() - 0.5},
        };
        double ground = ShieldBubbleGeometry.NO_GROUND;
        Vector3d at = new Vector3d();
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        for (double[] point : points) {
            shipToWorld.transformPosition(at.set(point[0], keel, point[1]));
            int x = (int) Math.floor(at.x);
            int z = (int) Math.floor(at.z);
            int top = (int) Math.floor(at.y - 0.01);
            for (int y = top; y > top - GROUND_PROBE_DEPTH; y--) {
                probe.set(x, y, z);
                if (!level.getBlockState(probe).getCollisionShape(level, probe).isEmpty()) {
                    ground = Math.max(ground, y + 1.0);
                    break;
                }
            }
        }
        return ground;
    }

    /**
     * One draw of quads with one texture.
     *
     * @param disc whether {@code t} is mapped into the atlas's disc tile rather than used as it is
     */
    private static void draw(Matrix4f pose, ResourceLocation texture, List<ShieldBubbleGeometry.Vertex> vertices,
            boolean disc) {
        if (vertices.isEmpty()) {
            return;
        }
        RenderSystem.setShaderTexture(0, texture);
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        try {
            for (ShieldBubbleGeometry.Vertex each : vertices) {
                float v = disc
                        ? ShieldFieldAtlas.DISC_V0 + (ShieldFieldAtlas.DISC_V1 - ShieldFieldAtlas.DISC_V0) * each.t()
                        : each.t();
                int argb = each.argb();
                buffer.vertex(pose, each.x(), each.y(), each.z())
                        .uv(each.s(), v)
                        .color(((argb >> 16) & 0xFF) / 255.0f, ((argb >> 8) & 0xFF) / 255.0f, (argb & 0xFF) / 255.0f,
                                ((argb >>> 24) & 0xFF) / 255.0f)
                        .endVertex();
            }
        } finally {
            tesselator.end();
        }
    }

    private static double clampUnit(float value) {
        if (!Float.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
