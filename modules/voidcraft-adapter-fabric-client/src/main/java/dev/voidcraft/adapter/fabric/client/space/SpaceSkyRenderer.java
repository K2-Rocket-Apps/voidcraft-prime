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
import dev.voidcraft.client.space.SkySettings;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.DimensionRenderingRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sky of {@code voidcraft:space} (ADR-0108 D14), registered through
 * {@code DimensionRenderingRegistry.registerSkyRenderer} as ADR-0060 D3 assigns it: the space background is
 * <i>not</i> an effect pass. Fabric cancels vanilla's sky for the dimension when a renderer is registered.
 *
 * <p>This class decides nothing about the sky. {@link SkyScene} turns the projection the server last sent
 * into draw primitives, in unit directions and angles, and this class emits them. The rules it follows
 * are ADR-0060's: every position is {@code double} arithmetic on a unit direction times a fixed sky radius,
 * cast to {@code float} only at vertex emission; no {@code PoseStack.translate} for a world offset; every
 * GL state it changes is restored in a {@code finally}; and it keeps <b>no per-camera cache</b>, because a
 * registered sky also runs inside the viewscreen's nested hull-camera pass, where it draws the reduced sky.
 *
 * <p>Two passes, because the scene orders its draws stars, dust, bodies. Stars and dust are emitted light
 * and blend additively. Bodies blend normally so a planet hides the stars behind it, and a planet disc is
 * lit per vertex from the nearest star's direction, which is exact when the star is much farther than the
 * planet and a plausible placeholder otherwise (ADR-0108: detailed planets are Issue #40's).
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
    private static final double AMBIENT = 0.2;

    private static boolean failedOnce;

    private SpaceSkyRenderer() {
    }

    /** Registers the sky renderer for {@code voidcraft:space}. Called once at client start. */
    public static void registerAll() {
        DimensionRenderingRegistry.registerSkyRenderer(SpaceDimension.LEVEL, SpaceSkyRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        try {
            draw(context);
        } catch (RuntimeException failure) {
            if (!failedOnce) {
                failedOnce = true;
                LOGGER.warn("The space sky failed to draw; this is said once and the frame is skipped", failure);
            }
        }
    }

    private static void draw(WorldRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        boolean fancy = client.options.graphicsMode().get() != GraphicsStatus.FAST;
        double verticalFov = 2.0 * Math.atan(1.0 / context.projectionMatrix().m11());
        SkySettings settings = SkySettings.from(AccessibilityHolder.get(), fancy, RenderPass.secondary(), verticalFov,
                Math.max(1, RenderPass.viewportHeightPixels()));
        SkyScene.Frame frame = SkyScene.build(SkyProjectionClientState.current(), settings);
        double seconds = (context.world().getGameTime() + (double) context.tickDelta()) / 20.0;

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            List<SkyDraw> draws = frame.draws();
            int emitted = frame.starCount() + frame.dustCount();

            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (int i = 0; i < emitted; i++) {
                    SkyDraw.Point point = (SkyDraw.Point) draws.get(i);
                    float alpha = point.alpha();
                    if (point.twinkle()) {
                        alpha *= (float) (0.85 + 0.15 * Math.sin(seconds * 2.7 + i * 1.7));
                    }
                    quad(buffer, pose, point, alpha);
                }
            } finally {
                tesselator.end();
            }

            if (draws.size() > emitted) {
                RenderSystem.defaultBlendFunc();
                buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
                try {
                    for (int i = emitted; i < draws.size(); i++) {
                        SkyDraw draw = draws.get(i);
                        if (draw instanceof SkyDraw.Point point) {
                            triangles(buffer, pose, point);
                        } else if (draw instanceof SkyDraw.Disc disc) {
                            disc(buffer, pose, disc);
                        }
                    }
                } finally {
                    tesselator.end();
                }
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

    /** A point as one camera-facing quad on the sky shell. */
    private static void quad(BufferBuilder buffer, Matrix4f pose, SkyDraw.Point point, float alpha) {
        double[][] basis = basis(point.direction());
        double half = SKY_RADIUS * Math.tan(point.radiusRadians());
        int rgb = point.rgb();
        corner(buffer, pose, point.direction(), basis, -half, -half, rgb, alpha);
        corner(buffer, pose, point.direction(), basis, half, -half, rgb, alpha);
        corner(buffer, pose, point.direction(), basis, half, half, rgb, alpha);
        corner(buffer, pose, point.direction(), basis, -half, half, rgb, alpha);
    }

    /** The same quad as two triangles, for the pass that draws triangles only. */
    private static void triangles(BufferBuilder buffer, Matrix4f pose, SkyDraw.Point point) {
        double[][] basis = basis(point.direction());
        double half = SKY_RADIUS * Math.tan(point.radiusRadians());
        int rgb = point.rgb();
        float alpha = point.alpha();
        double[][] corners = {{-half, -half}, {half, -half}, {half, half}, {-half, half}};
        int[] order = {0, 1, 2, 0, 2, 3};
        for (int index : order) {
            corner(buffer, pose, point.direction(), basis, corners[index][0], corners[index][1], rgb, alpha);
        }
    }

    /**
     * A disc: a lit sphere seen face on, as a centre, an inner ring and an outer ring, with each vertex
     * shaded by the normal it would have on a sphere. A star has no lit side and gets a corona instead.
     */
    private static void disc(BufferBuilder buffer, Matrix4f pose, SkyDraw.Disc disc) {
        WorldVector direction = disc.direction();
        double[][] basis = basis(direction);
        double radius = SKY_RADIUS * Math.tan(Math.min(disc.radiusRadians(), 1.2));
        double[] light = disc.lightDirection().map(l -> new double[] {
                dot(l, basis[0]), dot(l, basis[1]), -(l.x() * direction.x() + l.y() * direction.y()
                        + l.z() * direction.z())}).orElse(null);

        if (disc.glow()) {
            for (int k = 0; k < DISC_SEGMENTS; k++) {
                double a0 = 2.0 * Math.PI * k / DISC_SEGMENTS;
                double a1 = 2.0 * Math.PI * (k + 1) / DISC_SEGMENTS;
                double[] in0 = {Math.cos(a0) * radius, Math.sin(a0) * radius};
                double[] in1 = {Math.cos(a1) * radius, Math.sin(a1) * radius};
                double[] out0 = {in0[0] * CORONA_RADII, in0[1] * CORONA_RADII};
                double[] out1 = {in1[0] * CORONA_RADII, in1[1] * CORONA_RADII};
                int rgb = disc.rgb();
                corner(buffer, pose, direction, basis, in0[0], in0[1], rgb, 0.55f);
                corner(buffer, pose, direction, basis, out0[0], out0[1], rgb, 0.0f);
                corner(buffer, pose, direction, basis, out1[0], out1[1], rgb, 0.0f);
                corner(buffer, pose, direction, basis, in0[0], in0[1], rgb, 0.55f);
                corner(buffer, pose, direction, basis, out1[0], out1[1], rgb, 0.0f);
                corner(buffer, pose, direction, basis, in1[0], in1[1], rgb, 0.55f);
            }
        }

        for (int k = 0; k < DISC_SEGMENTS; k++) {
            double a0 = 2.0 * Math.PI * k / DISC_SEGMENTS;
            double a1 = 2.0 * Math.PI * (k + 1) / DISC_SEGMENTS;
            // The centre, the inner ring and the outer ring, each with the sphere normal it stands for.
            int centre = shade(disc.rgb(), light, 0.0, 0.0);
            int[] ringIn = {shade(disc.rgb(), light, INNER_RING * Math.cos(a0), INNER_RING * Math.sin(a0)),
                    shade(disc.rgb(), light, INNER_RING * Math.cos(a1), INNER_RING * Math.sin(a1))};
            int[] ringOut = {shade(disc.rgb(), light, Math.cos(a0), Math.sin(a0)),
                    shade(disc.rgb(), light, Math.cos(a1), Math.sin(a1))};
            double[][] in = {{Math.cos(a0) * INNER_RING * radius, Math.sin(a0) * INNER_RING * radius},
                    {Math.cos(a1) * INNER_RING * radius, Math.sin(a1) * INNER_RING * radius}};
            double[][] out = {{Math.cos(a0) * radius, Math.sin(a0) * radius},
                    {Math.cos(a1) * radius, Math.sin(a1) * radius}};
            float alpha = disc.alpha();
            corner(buffer, pose, direction, basis, 0.0, 0.0, centre, alpha);
            corner(buffer, pose, direction, basis, in[0][0], in[0][1], ringIn[0], alpha);
            corner(buffer, pose, direction, basis, in[1][0], in[1][1], ringIn[1], alpha);
            corner(buffer, pose, direction, basis, in[0][0], in[0][1], ringIn[0], alpha);
            corner(buffer, pose, direction, basis, out[0][0], out[0][1], ringOut[0], alpha);
            corner(buffer, pose, direction, basis, out[1][0], out[1][1], ringOut[1], alpha);
            corner(buffer, pose, direction, basis, in[0][0], in[0][1], ringIn[0], alpha);
            corner(buffer, pose, direction, basis, out[1][0], out[1][1], ringOut[1], alpha);
            corner(buffer, pose, direction, basis, in[1][0], in[1][1], ringIn[1], alpha);
        }
    }

    /**
     * The colour of a point on a lit disc: the base colour times an ambient floor plus the Lambert term
     * of the sphere normal {@code (x, y, sqrt(1 - x^2 - y^2))} against the light, in the disc's own
     * (right, up, towards-the-viewer) axes. With no light the colour is unshaded.
     */
    private static int shade(int rgb, double[] light, double x, double y) {
        if (light == null) {
            return rgb;
        }
        double z = Math.sqrt(Math.max(0.0, 1.0 - x * x - y * y));
        double lambert = Math.max(0.0, x * light[0] + y * light[1] + z * light[2]);
        double brightness = AMBIENT + (1.0 - AMBIENT) * lambert;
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
    private static void corner(BufferBuilder buffer, Matrix4f pose, WorldVector direction, double[][] basis,
            double u, double v, int rgb, float alpha) {
        double x = direction.x() * SKY_RADIUS + basis[0][0] * u + basis[1][0] * v;
        double y = direction.y() * SKY_RADIUS + basis[0][1] * u + basis[1][1] * v;
        double z = direction.z() * SKY_RADIUS + basis[0][2] * u + basis[1][2] * v;
        buffer.vertex(pose, (float) x, (float) y, (float) z)
                .color((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF,
                        Math.max(0, Math.min(255, Math.round(alpha * 255.0f))))
                .endVertex();
    }

    /** The disc's right and up axes: tangent to the sky shell at {@code direction}, with a stable up. */
    private static double[][] basis(WorldVector direction) {
        double refX = 0.0;
        double refY = 1.0;
        double refZ = 0.0;
        if (Math.abs(direction.y()) > 0.999) {
            refX = 1.0;
            refY = 0.0;
        }
        double rx = direction.y() * refZ - direction.z() * refY;
        double ry = direction.z() * refX - direction.x() * refZ;
        double rz = direction.x() * refY - direction.y() * refX;
        double rl = Math.sqrt(rx * rx + ry * ry + rz * rz);
        rx /= rl;
        ry /= rl;
        rz /= rl;
        double ux = ry * direction.z() - rz * direction.y();
        double uy = rz * direction.x() - rx * direction.z();
        double uz = rx * direction.y() - ry * direction.x();
        return new double[][] {{rx, ry, rz}, {ux, uy, uz}};
    }

    private static double dot(WorldVector vector, double[] axis) {
        return vector.x() * axis[0] + vector.y() * axis[1] + vector.z() * axis[2];
    }
}
