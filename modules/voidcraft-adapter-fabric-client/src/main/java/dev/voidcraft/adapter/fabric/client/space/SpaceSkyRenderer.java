package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.space.SkyDraw;
import dev.voidcraft.client.space.SkyScene;
import dev.voidcraft.client.space.SkySceneCache;
import dev.voidcraft.client.space.SkySettings;
import dev.voidcraft.client.space.ViewCone;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.fabricmc.fabric.api.client.rendering.v1.DimensionRenderingRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sky of {@code voidcraft:space} (ADR-0109 D14), registered through
 * {@code DimensionRenderingRegistry.registerSkyRenderer} as ADR-0060 D3 assigns it: the space background is
 * <i>not</i> an effect pass. Fabric cancels vanilla's sky for the dimension when a renderer is registered.
 *
 * <p>This class decides nothing about the sky. {@link SkyScene} turns the projection the server last sent
 * into draw primitives, in unit directions and angles, and this class emits them. The rules it follows
 * are ADR-0060's: every position is {@code double} arithmetic on a unit direction times a fixed sky radius,
 * cast to {@code float} only at vertex emission; no {@code PoseStack.translate} for a world offset; every
 * GL state it changes is restored in a {@code finally}; and it keeps <b>no per-camera cache</b>, because a
 * registered sky also runs inside the viewscreen's nested hull-camera pass, where it draws the reduced sky.
 * The only thing it remembers is {@link SkySceneCache}'s frames, keyed by the projection and the settings,
 * so the nested pass is one more entry and not a camera the cache knows about.
 *
 * <p>Two passes, because the scene orders its draws stars, dust, bodies. Stars and dust are emitted light
 * and blend additively. Bodies blend normally so a planet hides the stars behind it, and a planet disc is
 * lit per vertex from the nearest star's direction, which is exact when the star is much farther than the
 * planet and a plausible placeholder otherwise (ADR-0109: detailed planets are Issue #40's).
 *
 * <p>A failure in a frame is counted, logged once, and skipped: a bad sky must not take the client down.
 */
public final class SpaceSkyRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    /** Where the sky shell is, in blocks from the camera: inside the far plane at any render distance. */
    private static final double SKY_RADIUS = 100.0;

    private static final int DISC_SEGMENTS = 24;
    private static final double INNER_RING = 0.55;
    private static final double CORONA_RADII = 2.4;
    /** How opaque a glowing disc's corona is where it leaves the disc, before a pulse scales it. */
    private static final float CORONA_ALPHA = 0.55f;
    private static final double AMBIENT = 0.2;
    /** How much the plain disc's edge is lifted above its night side. */
    private static final double LIMB = 0.3;

    private static final SkySceneCache SCENES = new SkySceneCache();

    private static boolean failedOnce;

    /** Frames in a row with no usable projection, and how many of them are worth a warning. */
    private static final int UNUSABLE_FRAMES_BEFORE_WARNING = 120;

    private static int unusableFrames;

    private SpaceSkyRenderer() {
    }

    /** Registers the sky renderer for {@code voidcraft:space}. Called once at client start. */
    public static void registerAll() {
        DimensionRenderingRegistry.registerSkyRenderer(SpaceDimension.LEVEL, SpaceSkyRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() != null && context.matrixStack() != null && context.camera() != null) {
            render(context.world(), context.matrixStack(), context.projectionMatrix(), context.tickDelta());
        }
    }

    /**
     * Draws the sky of space, and the crew's warp over it, into the target that is bound.
     *
     * @param world the level
     * @param poses the view's rotation
     * @param projection the picture's projection
     * @param tickDelta how far the frame is into its tick
     */
    public static void render(ClientLevel world, PoseStack poses, Matrix4f projection, float tickDelta) {
        try {
            draw(world, poses, projection, tickDelta);
        } catch (RuntimeException failure) {
            if (!failedOnce) {
                failedOnce = true;
                LOGGER.warn("The space sky failed to draw; this is said once and the frame is skipped", failure);
            }
        }
    }

    private static void draw(ClientLevel world, PoseStack poses, Matrix4f projection, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        boolean fancy = client.options.graphicsMode().get() != GraphicsStatus.FAST;
        OptionalDouble usableFov = SkySettings.verticalFovOf(projection.m11());
        if (usableFov.isEmpty()) {
            // The first frame after logging in straight into this dimension has a NaN projection. There is nothing to
            // draw against, the next frame has a real one, and that is not worth a stack trace; but a projection that
            // stayed unusable would leave the player with no sky, so that is said once.
            if (++unusableFrames == UNUSABLE_FRAMES_BEFORE_WARNING) {
                LOGGER.warn("The space sky has had no usable projection for {} frames running and is not drawn",
                        UNUSABLE_FRAMES_BEFORE_WARNING);
            }
            return;
        }
        unusableFrames = 0;
        SkySettings settings = SkySettings.from(AccessibilityHolder.get(), fancy, RenderPass.secondary(),
                usableFov.getAsDouble(), Math.max(1, RenderPass.viewportHeightPixels()));
        SkyScene.Frame frame = SCENES.frame(SkyProjectionClientState.current(), settings);
        double seconds = (world.getGameTime() + (double) tickDelta) / 20.0;

        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            List<SkyDraw> draws = frame.draws();
            int emitted = frame.starCount() + frame.dustCount();
            Basis basis = new Basis();

            // ADR-0126 D3: the galaxy's light behind everything, added to the black.
            if (SpaceVisualSettings.backdrop()) {
                SpaceTextures.backdrop(settings.colorSafePalette())
                        .ifPresent(id -> backdrop(buffer, tesselator, pose, id));
            }

            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (int i = 0; i < emitted; i++) {
                    SkyDraw.Point point = (SkyDraw.Point) draws.get(i);
                    float alpha = point.alpha();
                    if (point.twinkle()) {
                        alpha *= (float) (0.85 + 0.15 * Math.sin(seconds * 2.7 + i * 1.7));
                    }
                    quad(buffer, pose, point, alpha, basis);
                }
            } finally {
                tesselator.end();
            }

            // ADR-0126 D4: stars, planets and moons as themselves, farthest first. The frame's order is the drawing
            // order: the bodies the sky did not present come before the presented ones (behind them) and every other
            // glyph after, so each run of glyphs between two celestials is one batch drawn in its place.
            List<SkyDraw> glyphs = new ArrayList<>();
            CelestialPass celestials = new CelestialPass(pose, settings, frame, viewCone(pose, projection));
            for (int i = emitted; i < draws.size(); i++) {
                SkyDraw draw = draws.get(i);
                if (draw instanceof SkyDraw.Celestial celestial) {
                    glyphs(buffer, tesselator, pose, glyphs, basis, seconds);
                    if (!celestials.draw(celestial)) {
                        // In its place in the farthest-first order, at the pose the decision judged it by: a small
                        // far body must not land on top of a nearer cube.
                        disc(buffer, tesselator, pose, celestials.fallbackFor(celestial), basis, seconds);
                    }
                } else {
                    glyphs.add(draw);
                }
            }
            celestials.finish(SkyProjectionClientState.current());
            glyphs(buffer, tesselator, pose, glyphs, basis, seconds);
            // Issue #43, ADR-0171 D9: the crew's warp over the sky, from the warp records alone.
            dev.voidcraft.adapter.fabric.client.warp.WarpClient.drawSky(pose, projection);
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** Draws a run of glyphs as one batch, in order, and empties the run. */
    private static void glyphs(BufferBuilder buffer, Tesselator tesselator, Matrix4f pose, List<SkyDraw> glyphs,
            Basis basis, double seconds) {
        if (glyphs.isEmpty()) {
            return;
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.defaultBlendFunc();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (SkyDraw draw : glyphs) {
                if (draw instanceof SkyDraw.Point point) {
                    triangles(buffer, pose, point, basis);
                } else if (draw instanceof SkyDraw.Disc disc) {
                    disc(buffer, pose, disc, basis, disc.opacityFactor(seconds));
                }
            }
        } finally {
            tesselator.end();
            glyphs.clear();
        }
    }

    /** One plain disc as a batch of its own, so it can be drawn between two cubes. */
    private static void disc(BufferBuilder buffer, Tesselator tesselator, Matrix4f pose, SkyDraw.Disc disc,
            Basis basis, double seconds) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.defaultBlendFunc();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        try {
            disc(buffer, pose, disc, basis, disc.opacityFactor(seconds));
        } finally {
            tesselator.end();
        }
    }

    /** The picture's four corners in normalised device coordinates, on the far plane. */
    private static final float[][] NDC_CORNERS = {{-1.0f, -1.0f}, {1.0f, -1.0f}, {1.0f, 1.0f}, {-1.0f, 1.0f}};

    /**
     * What the camera sees, as the cone round its look direction that holds its frustum: the forward direction is
     * the third row of the sky's view rotation, negated, and the cone is the widest of the picture's four corners
     * unprojected through the whole projection. Vanilla multiplies the hurt tilt, the view bob and the nausea spin and
     * stretch into the projection, so reading only its two scales could cull a body at the edge of a distorted view.
     */
    private static Optional<ViewCone> viewCone(Matrix4f view, Matrix4f projection) {
        Matrix4f inverse = new Matrix4f(projection);
        if (!Float.isFinite(inverse.determinant()) || inverse.determinant() == 0.0f) {
            return Optional.empty();
        }
        inverse.invert();
        // View-space points, not world vectors: they stay plain numbers until ViewCone has turned them into angles.
        double[][] corners = new double[NDC_CORNERS.length][];
        Vector3f corner = new Vector3f();
        for (int i = 0; i < NDC_CORNERS.length; i++) {
            inverse.transformProject(NDC_CORNERS[i][0], NDC_CORNERS[i][1], 1.0f, corner);
            corners[i] = new double[] {corner.x(), corner.y(), corner.z()};
        }
        double length = Math.sqrt((double) view.m02() * view.m02() + (double) view.m12() * view.m12()
                + (double) view.m22() * view.m22());
        if (!(length > 1.0e-6)) {
            return Optional.empty();
        }
        WorldVector forward = new WorldVector(-view.m02() / length, -view.m12() / length, -view.m22() / length);
        return Optional.of(ViewCone.containing(forward, corners));
    }

    /** Latitude and longitude steps of the backdrop's sphere. */
    private static final int BACKDROP_RINGS = 24;
    private static final int BACKDROP_SEGMENTS = 48;

    /**
     * The galaxy backdrop as a textured sphere around the camera, added to what is there: it can only brighten
     * the black, so it never dims a star.
     */
    private static void backdrop(BufferBuilder buffer, Tesselator tesselator, Matrix4f pose, int texture) {
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        try {
            double radius = SKY_RADIUS * 1.2;
            for (int ring = 0; ring < BACKDROP_RINGS; ring++) {
                double v0 = (double) ring / BACKDROP_RINGS;
                double v1 = (double) (ring + 1) / BACKDROP_RINGS;
                for (int segment = 0; segment < BACKDROP_SEGMENTS; segment++) {
                    double u0 = (double) segment / BACKDROP_SEGMENTS;
                    double u1 = (double) (segment + 1) / BACKDROP_SEGMENTS;
                    backdropVertex(buffer, pose, radius, u0, v0);
                    backdropVertex(buffer, pose, radius, u0, v1);
                    backdropVertex(buffer, pose, radius, u1, v1);
                    backdropVertex(buffer, pose, radius, u1, v0);
                }
            }
        } finally {
            tesselator.end();
        }
    }

    /** One backdrop vertex at the picture's {@code (u, v)}, in GalaxyBackdrop's layout. */
    private static void backdropVertex(BufferBuilder buffer, Matrix4f pose, double radius, double u, double v) {
        double latitude = Math.PI / 2.0 - Math.PI * v;
        double longitude = 2.0 * Math.PI * u;
        double ring = Math.cos(latitude);
        buffer.vertex(pose, (float) (radius * ring * Math.cos(longitude)), (float) (radius * Math.sin(latitude)),
                (float) (radius * ring * Math.sin(longitude))).uv((float) u, (float) v).endVertex();
    }

    /**
     * A disc's right and up axes, tangent to the sky shell at its direction, with a stable up. One
     * instance is reused for every draw of a frame: a review found a fresh set of arrays per draw was
     * most of the allocation in drawing a few thousand stars.
     */
    private static final class Basis {

        double rx;
        double ry;
        double rz;
        double ux;
        double uy;
        double uz;

        Basis of(WorldVector direction) {
            double refX = 0.0;
            double refY = 1.0;
            double refZ = 0.0;
            if (Math.abs(direction.y()) > 0.999) {
                refX = 1.0;
                refY = 0.0;
            }
            double x = direction.y() * refZ - direction.z() * refY;
            double y = direction.z() * refX - direction.x() * refZ;
            double z = direction.x() * refY - direction.y() * refX;
            double length = Math.sqrt(x * x + y * y + z * z);
            rx = x / length;
            ry = y / length;
            rz = z / length;
            ux = ry * direction.z() - rz * direction.y();
            uy = rz * direction.x() - rx * direction.z();
            uz = rx * direction.y() - ry * direction.x();
            return this;
        }

        double dotRight(WorldVector vector) {
            return vector.x() * rx + vector.y() * ry + vector.z() * rz;
        }

        double dotUp(WorldVector vector) {
            return vector.x() * ux + vector.y() * uy + vector.z() * uz;
        }
    }

    /** A point as one camera-facing quad on the sky shell. */
    private static void quad(BufferBuilder buffer, Matrix4f pose, SkyDraw.Point point, float alpha, Basis basis) {
        basis.of(point.direction());
        double half = SKY_RADIUS * Math.tan(point.radiusRadians());
        int rgb = point.rgb();
        corner(buffer, pose, point.direction(), basis, -half, -half, rgb, alpha);
        corner(buffer, pose, point.direction(), basis, half, -half, rgb, alpha);
        corner(buffer, pose, point.direction(), basis, half, half, rgb, alpha);
        corner(buffer, pose, point.direction(), basis, -half, half, rgb, alpha);
    }

    /** The same quad as two triangles, for the pass that draws triangles only. */
    private static void triangles(BufferBuilder buffer, Matrix4f pose, SkyDraw.Point point, Basis basis) {
        basis.of(point.direction());
        double half = SKY_RADIUS * Math.tan(point.radiusRadians());
        int rgb = point.rgb();
        float alpha = point.alpha();
        WorldVector direction = point.direction();
        corner(buffer, pose, direction, basis, -half, -half, rgb, alpha);
        corner(buffer, pose, direction, basis, half, -half, rgb, alpha);
        corner(buffer, pose, direction, basis, half, half, rgb, alpha);
        corner(buffer, pose, direction, basis, -half, -half, rgb, alpha);
        corner(buffer, pose, direction, basis, half, half, rgb, alpha);
        corner(buffer, pose, direction, basis, -half, half, rgb, alpha);
    }

    /**
     * A disc: a lit sphere seen face on, as a centre, an inner ring and an outer ring, with each vertex
     * shaded by the normal it would have on a sphere. A star has no lit side and gets a corona instead.
     */
    private static void disc(BufferBuilder buffer, Matrix4f pose, SkyDraw.Disc disc, Basis basis,
            double opacityFactor) {
        WorldVector direction = disc.direction();
        basis.of(direction);
        double radius = SKY_RADIUS * Math.tan(Math.min(disc.radiusRadians(), 1.2));
        boolean lit = disc.lightDirection().isPresent();
        double lightRight = 0.0;
        double lightUp = 0.0;
        double lightToward = 0.0;
        if (lit) {
            WorldVector light = disc.lightDirection().orElseThrow();
            lightRight = basis.dotRight(light);
            lightUp = basis.dotUp(light);
            lightToward = -(light.x() * direction.x() + light.y() * direction.y() + light.z() * direction.z());
        }
        int rgb = disc.rgb();
        float alpha = (float) (disc.alpha() * opacityFactor);
        float coronaAlpha = (float) (CORONA_ALPHA * opacityFactor);

        if (disc.glow()) {
            for (int k = 0; k < DISC_SEGMENTS; k++) {
                double a0 = 2.0 * Math.PI * k / DISC_SEGMENTS;
                double a1 = 2.0 * Math.PI * (k + 1) / DISC_SEGMENTS;
                double in0u = Math.cos(a0) * radius;
                double in0v = Math.sin(a0) * radius;
                double in1u = Math.cos(a1) * radius;
                double in1v = Math.sin(a1) * radius;
                double out0u = in0u * CORONA_RADII;
                double out0v = in0v * CORONA_RADII;
                double out1u = in1u * CORONA_RADII;
                double out1v = in1v * CORONA_RADII;
                corner(buffer, pose, direction, basis, in0u, in0v, rgb, coronaAlpha);
                corner(buffer, pose, direction, basis, out0u, out0v, rgb, 0.0f);
                corner(buffer, pose, direction, basis, out1u, out1v, rgb, 0.0f);
                corner(buffer, pose, direction, basis, in0u, in0v, rgb, coronaAlpha);
                corner(buffer, pose, direction, basis, out1u, out1v, rgb, 0.0f);
                corner(buffer, pose, direction, basis, in1u, in1v, rgb, coronaAlpha);
            }
        }

        for (int k = 0; k < DISC_SEGMENTS; k++) {
            double a0 = 2.0 * Math.PI * k / DISC_SEGMENTS;
            double a1 = 2.0 * Math.PI * (k + 1) / DISC_SEGMENTS;
            double c0 = Math.cos(a0);
            double s0 = Math.sin(a0);
            double c1 = Math.cos(a1);
            double s1 = Math.sin(a1);
            // The centre, the inner ring and the outer ring, each with the sphere normal it stands for.
            int centre = shade(rgb, lit, lightRight, lightUp, lightToward, 0.0, 0.0);
            int in0 = shade(rgb, lit, lightRight, lightUp, lightToward, INNER_RING * c0, INNER_RING * s0);
            int in1 = shade(rgb, lit, lightRight, lightUp, lightToward, INNER_RING * c1, INNER_RING * s1);
            int out0 = shade(rgb, lit, lightRight, lightUp, lightToward, c0, s0);
            int out1 = shade(rgb, lit, lightRight, lightUp, lightToward, c1, s1);
            double in0u = c0 * INNER_RING * radius;
            double in0v = s0 * INNER_RING * radius;
            double in1u = c1 * INNER_RING * radius;
            double in1v = s1 * INNER_RING * radius;
            double out0u = c0 * radius;
            double out0v = s0 * radius;
            double out1u = c1 * radius;
            double out1v = s1 * radius;
            corner(buffer, pose, direction, basis, 0.0, 0.0, centre, alpha);
            corner(buffer, pose, direction, basis, in0u, in0v, in0, alpha);
            corner(buffer, pose, direction, basis, in1u, in1v, in1, alpha);
            corner(buffer, pose, direction, basis, in0u, in0v, in0, alpha);
            corner(buffer, pose, direction, basis, out0u, out0v, out0, alpha);
            corner(buffer, pose, direction, basis, out1u, out1v, out1, alpha);
            corner(buffer, pose, direction, basis, in0u, in0v, in0, alpha);
            corner(buffer, pose, direction, basis, out1u, out1v, out1, alpha);
            corner(buffer, pose, direction, basis, in1u, in1v, in1, alpha);
        }
    }

    /**
     * The colour of a point on a lit disc: the base colour times an ambient floor plus the Lambert term
     * of the sphere normal {@code (x, y, sqrt(1 - x^2 - y^2))} against the light, in the disc's own
     * (right, up, towards-the-viewer) axes. With no light the colour is unshaded.
     */
    private static int shade(int rgb, boolean lit, double lightRight, double lightUp, double lightToward, double x,
            double y) {
        if (!lit) {
            return rgb;
        }
        double z = Math.sqrt(Math.max(0.0, 1.0 - x * x - y * y));
        double lambert = Math.max(0.0, x * lightRight + y * lightUp + z * lightToward);
        // A faint lit limb, so a body seen from its night side is a dark ball with an edge, not a hole in the sky.
        double brightness = Math.min(1.0, AMBIENT + (1.0 - AMBIENT) * lambert + LIMB * (1.0 - z));
        int r = (int) Math.round(((rgb >> 16) & 0xFF) * brightness);
        int g = (int) Math.round(((rgb >> 8) & 0xFF) * brightness);
        int b = (int) Math.round((rgb & 0xFF) * brightness);
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Emits one vertex at {@code direction * R + right * u + up * v}, in {@code double} until the cast.
     *
     * @param u the offset along the disc's right axis, in blocks on the sky shell
     * @param v the offset along its up axis
     */
    private static void corner(BufferBuilder buffer, Matrix4f pose, WorldVector direction, Basis basis, double u,
            double v, int rgb, float alpha) {
        double x = direction.x() * SKY_RADIUS + basis.rx * u + basis.ux * v;
        double y = direction.y() * SKY_RADIUS + basis.ry * u + basis.uy * v;
        double z = direction.z() * SKY_RADIUS + basis.rz * u + basis.uz * v;
        buffer.vertex(pose, (float) x, (float) y, (float) z)
                .color((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF,
                        Math.max(0, Math.min(255, Math.round(alpha * 255.0f))))
                .endVertex();
    }
}
