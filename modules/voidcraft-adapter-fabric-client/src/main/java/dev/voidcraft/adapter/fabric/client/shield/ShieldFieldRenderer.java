package dev.voidcraft.adapter.fabric.client.shield;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.vs.client.shield.ShieldBubbleGeometry;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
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
 * <p><b>Two textures, vanilla's shader.</b> The bubble samples one periodic tile of glowing cloud and
 * veins ({@link #BUBBLE_TEXTURE_PATH}), tinted per vertex; the impact flash samples the soft disc of
 * {@link ShieldFieldAtlas}. No shader mod, no resource pack: both ship in the mod jar and the shader
 * is vanilla's own position-texture-colour program.
 *
 * <p><b>Bounded.</b> A bubble is at most {@link ShieldBubbleGeometry#MAX_QUADS} quads, for at most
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
 * <p><b>A very large capital hull lights where she is hit</b> (ADR-0090). The bubble
 * encloses a hull's bounding box, and for the USS Cosco that ellipsoid stands hundreds of metres off her
 * skin: a hit lit a patch of it out beyond the corvette that fired, which read as the corvette's own
 * shield being struck, and nothing lit on her. So a ship whose bubble's longest radius exceeds
 * {@link #LOCAL_DOME_ABOVE_METRES} draws each live event as its own small dome instead, standing on her
 * skin where the shot met it: from the event's committed anchor, straight in along its face's normal to
 * the first of her blocks the client holds ({@link #hullUnder}), the same line the anchor was moved out
 * along. The walk is bounded, and it is made once for each new anchor, not every frame. When the client holds
 * none of her blocks along that line (a client far from her, whose chunks were never sent) the dome stands at the
 * anchor itself, on her field's face, not at her middle (ADR-0101).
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

    /** Keep a capital ship's full field visible through Tempest's roughly 220 m longest radius. */
    static final double LOCAL_DOME_ABOVE_METRES = 300.0;

    /** A local dome's radius. */
    static final double LOCAL_DOME_METRES = 14.0;

    /** How far a local dome's centre sits inside the hull, as a share of its radius. */
    static final double LOCAL_DOME_SUNK = 0.4;

    /** The furthest the walk from an anchor to the hull goes, in blocks. */
    static final int HULL_WALK_LIMIT = 640;

    /** Where each recent anchor met the hull, so the walk is made once an anchor, not once a frame. */
    private static final java.util.Map<String, ModelPoint> HULL_POINTS = new java.util.LinkedHashMap<>(64, 0.75f,
            true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, ModelPoint> eldest) {
            return size() > 128;
        }
    };

    private ShieldFieldRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ShieldFieldRenderer::render);
    }

    /** Limits decorative flare sources without removing any shield shell. */
    static int flareCount(int available, int remaining) {
        return Math.max(0, Math.min(available, remaining));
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

        // Every coordinate is built relative to the camera, in double, before anything is cast to
        // float for the vertex buffer, so a ship far from the world origin does not jitter.
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        Vector3f left = context.camera().getLeftVector();
        Vector3f upward = context.camera().getUpVector();
        Vector3d right = new Vector3d(-left.x(), -left.y(), -left.z());
        Vector3d up = new Vector3d(upward.x(), upward.y(), upward.z());
        List<Bubble> bubbles = new ArrayList<>();
        for (ShieldImpactEffects.ShipRipples ship : byShip) {
            if (ship.bubbles().isEmpty()) {
                continue;
            }
            Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(
                    context.world(), ship.shipId());
            Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(context.world(), ship.shipId());
            if (shipToWorld.isEmpty() || extent.isEmpty()) {
                // Skipped for this frame only: a ship can be absent from the client for a frame —
                // mid load, or the impact packet beat its spawn — and its events expire on their own.
                continue;
            }
            ShieldBubbleShape shape = ShieldBubbleShape.around(
                    ShieldFieldGeometry.fittedTo(extent.get(), ShieldFieldGeometry.standard()));
            Vector3d centre = shipToWorld.get().transformPosition(
                    new Vector3d(shape.centre().x(), shape.centre().y(), shape.centre().z()));
            bubbles.add(new Bubble(ship, shipToWorld.get(), shape, centre.distanceSquared(viewpoint),
                    groundUnder(context.world(), shipToWorld.get(), extent.get()), extent.get()));
        }
        bubbles.sort(Comparator.comparingDouble(Bubble::distanceSquared));
        List<ShieldBubbleGeometry.Vertex> shells = new ArrayList<>();
        List<ShieldBubbleGeometry.Vertex> flares = new ArrayList<>();
        int flareRemaining = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get().profile()
                .targets().shieldEffects();
        for (Bubble bubble : bubbles.subList(0, Math.min(MAX_BUBBLES_PER_FRAME, bubbles.size()))) {
            if (usesLocalDomes(bubble.shape())) {
                for (ShieldBubbleSpec spec : bubble.ship().bubbles()) {
                    ShieldBubbleShape dome = domeAt(context.world(), bubble, spec);
                    List<ShieldBubbleSpec> one = List.of(spec);
                    shells.addAll(ShieldBubbleGeometry.build(
                            bubble.shipToWorld(), dome, one, viewpoint, bubble.ground()));
                    if (flareRemaining > 0) {
                        var batch = ShieldBubbleGeometry.flares(bubble.shipToWorld(), dome, one, viewpoint, right, up,
                                bubble.ground(), flareRemaining);
                        flares.addAll(batch.vertices());
                        flareRemaining -= batch.sources();
                    }
                }
                continue;
            }
            shells.addAll(ShieldBubbleGeometry.build(
                    bubble.shipToWorld(), bubble.shape(), bubble.ship().bubbles(), viewpoint, bubble.ground()));
            if (flareRemaining > 0) {
                var batch = ShieldBubbleGeometry.flares(bubble.shipToWorld(), bubble.shape(),
                        bubble.ship().bubbles(), viewpoint, right, up, bubble.ground(), flareRemaining);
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

    /** Only fields much larger than Tempest's use impact-local domes. */
    static boolean usesLocalDomes(ShieldBubbleShape shape) {
        ModelVector radii = shape.radii();
        return Math.max(radii.x(), Math.max(radii.y(), radii.z())) > LOCAL_DOME_ABOVE_METRES;
    }

    /**
     * The small dome one event on a capital hull is drawn as: a sphere of {@link #LOCAL_DOME_METRES}
     * whose centre is sunk {@link #LOCAL_DOME_SUNK} of its radius into her hull where the event's anchor
     * meets it, so the part above her skin is a shallow dome round the hit.
     */
    private static ShieldBubbleShape domeAt(ClientLevel level, Bubble bubble, ShieldBubbleSpec spec) {
        ModelPoint hull = HULL_POINTS.computeIfAbsent(bubble.ship().shipId() + "|" + spec.region() + "|"
                + spec.origin().x() + "|" + spec.origin().y() + "|" + spec.origin().z(),
                key -> hullUnder(level, spec.origin(), spec.region().outwardAxis(), bubble.extent()));
        ModelVector out = spec.region().outwardAxis();
        double sunk = LOCAL_DOME_METRES * LOCAL_DOME_SUNK;
        return new ShieldBubbleShape(
                new ModelPoint(hull.x() - out.x() * sunk, hull.y() - out.y() * sunk, hull.z() - out.z() * sunk),
                new ModelVector(LOCAL_DOME_METRES, LOCAL_DOME_METRES, LOCAL_DOME_METRES));
    }

    /**
     * Where a line from an anchor, straight in along its face's inward normal, first meets one of the
     * ship's blocks the client holds: the outer face of that block. At most {@link #HULL_WALK_LIMIT}
     * blocks and never past her far side; a line that meets none of her blocks the client holds ends at
     * the anchor itself.
     *
     * @param level the client level, which holds her blocks at their ship-local positions
     * @param anchor the event's committed anchor, ship-local
     * @param outward its face's outward axis
     * @param extent her block extent, ship-local
     * @return the hull point, ship-local, or the anchor when the client holds no block along the line
     */
    static ModelPoint hullUnder(ClientLevel level, ModelPoint anchor, ModelVector outward, BlockRegion extent) {
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        double middleX = (extent.min().x() + extent.max().x() + 1) / 2.0;
        double middleY = (extent.min().y() + extent.max().y() + 1) / 2.0;
        double middleZ = (extent.min().z() + extent.max().z() + 1) / 2.0;
        for (int step = 0; step < HULL_WALK_LIMIT; step++) {
            double x = anchor.x() - outward.x() * step;
            double y = anchor.y() - outward.y() * step;
            double z = anchor.z() - outward.z() * step;
            if (x < extent.min().x() - 16 || x > extent.max().x() + 17 || y < extent.min().y() - 16
                    || y > extent.max().y() + 17 || z < extent.min().z() - 16 || z > extent.max().z() + 17) {
                if (step > 0 && (outward.x() * (x - middleX) + outward.y() * (y - middleY)
                        + outward.z() * (z - middleZ)) < 0) {
                    break;
                }
                continue;
            }
            probe.set((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
            if (!level.getBlockState(probe).isAir()) {
                double back = 0.5;
                return new ModelPoint(x + outward.x() * back, y + outward.y() * back, z + outward.z() * back);
            }
        }
        // The client holds none of her blocks along that line: she is longer than the client's view of her
        // shipyard, and the chunks this far along her may never have been sent. The dome stands where the
        // server committed the event instead, on her field's face, rather than at her middle, which is
        // inside her hull and shows nothing.
        return anchor;
    }

    /**
     * One ship's bubble this frame, how far it is from the camera, for choosing the nearest, and the
     * ground under her, if she is resting on any.
     */
    private record Bubble(
            ShieldImpactEffects.ShipRipples ship, Matrix4dc shipToWorld, ShieldBubbleShape shape,
            double distanceSquared, double ground, BlockRegion extent) {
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
