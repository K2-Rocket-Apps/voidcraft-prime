package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * The warp tunnel and spin-up stretch in {@code voidcraft:space}'s sky (Issue #43, ADR-0171 D9), drawn by the sky pass
 * from {@link WarpClient}'s visuals, so every window and every viewscreen hull camera, which draw the same sky, show
 * it. Streaks rush from a vanishing point ahead of the bow, past and behind; a bloom marks the vanishing point and the
 * destination star grows there as the lane runs out. All geometry is in the sky's own camera-rotation frame, the same
 * shell the stars are on; nothing here reads or changes the world.
 */
final class WarpTunnel {

    /** Streaks drawn with fancy graphics, and with fast. */
    static final int FANCY_STREAKS = 900;
    static final int FAST_STREAKS = 320;
    private static final double LENGTH = 320.0;
    private static final double SPEED = 260.0;

    private WarpTunnel() {
    }

    /**
     * @param pose the sky pass's pose (camera rotation only)
     * @param heading the direction of travel, world x and z
     * @param tunnel how much of the sky is the tunnel, 0 to 1
     * @param stretch how far spin-up has stretched the stars, 0 to 1
     * @param progress how far along the lane, 0 to 1
     * @param seconds the client clock, seconds
     * @param fancy fancy graphics
     * @param reducedMotion whether motion is reduced (the streaks crawl)
     * @param colorSafe whether to use the colour-safe palette
     */
    static void draw(Matrix4f pose, double[] heading, double tunnel, double stretch, double progress, double seconds,
            boolean fancy, boolean reducedMotion, boolean colorSafe) {
        if (tunnel <= 0 && stretch <= 0) {
            return;
        }
        double dx = heading[0];
        double dz = heading[1];
        // The tunnel's basis: d ahead, u up, r to the right.
        double rx = -dz;
        double rz = dx;
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            if (tunnel > 0) {
                // A deep, faintly coloured throat behind the streaks, and the bloom at the vanishing point.
                throat(buffer, pose, dx, dz, rx, rz, tunnel, colorSafe);
                streaks(buffer, pose, dx, dz, rx, rz, tunnel, seconds, fancy ? FANCY_STREAKS : FAST_STREAKS,
                        reducedMotion ? 0.12 : 1.0, colorSafe);
                destination(buffer, pose, dx, dz, rx, rz, tunnel, progress, seconds);
            }
            if (stretch > 0) {
                spinUp(buffer, pose, dx, dz, rx, rz, stretch, fancy ? 420 : 160);
            }
        } finally {
            tesselator.end();
            RenderSystem.defaultBlendFunc();
        }
    }

    /** One streak a seeded random direction round the axis, rushing from ahead to behind. */
    private static void streaks(BufferBuilder buffer, Matrix4f pose, double dx, double dz, double rx, double rz,
            double tunnel, double seconds, int count, double speedScale, boolean colorSafe) {
        for (int i = 0; i < count; i++) {
            double angle = hash(i, 1) * Math.PI * 2;
            // Most streaks well off the axis; a few close in, so the throat is not empty.
            double radius = 6 + 70 * Math.pow(hash(i, 2), 0.7);
            double phase = hash(i, 3) * LENGTH;
            double speed = SPEED * (0.6 + 0.8 * hash(i, 4)) * speedScale;
            double along = LENGTH / 2 - ((phase + seconds * speed) % LENGTH);
            double length = (8 + 36 * hash(i, 5)) * speedScale + 2;
            double side = Math.cos(angle) * radius;
            double up = Math.sin(angle) * radius;
            double x0 = dx * along + rx * side;
            double y0 = up;
            double z0 = dz * along + rz * side;
            double x1 = x0 - dx * length;
            double z1 = z0 - dz * length;
            // Brightest as it sweeps past, faint far ahead.
            double fade = 1 - Math.abs(along) / (LENGTH / 2);
            float alpha = (float) (tunnel * Math.min(1, 0.2 + fade * 1.1) * (0.45 + 0.55 * hash(i, 6)));
            int[] rgb = colour(hash(i, 7), colorSafe);
            segment(buffer, pose, x0, y0, z0, x1, y0, z1, 0.18 + 0.35 * hash(i, 8), rgb, alpha);
        }
    }

    private static void throat(BufferBuilder buffer, Matrix4f pose, double dx, double dz, double rx, double rz,
            double tunnel, boolean colorSafe) {
        // Concentric rings of soft colour down the tunnel, nearest faint, the vanishing point a white-blue bloom.
        int rings = 14;
        for (int ring = 0; ring < rings; ring++) {
            double along = 20 + ring * 9.0;
            double radius = 80 - ring * 5.2;
            int[] rgb = colorSafe ? new int[] {70, 110, 200} : ring % 2 == 0 ? new int[] {40, 70, 170}
                    : new int[] {90, 50, 160};
            float alpha = (float) (tunnel * 0.05 * (ring + 1) / rings);
            disc(buffer, pose, dx * along, 0, dz * along, rx, rz, radius, rgb, alpha, 0f);
        }
        disc(buffer, pose, dx * 140, 0, dz * 140, rx, rz, 14, new int[] {190, 220, 255}, (float) (tunnel * 0.55),
                0f);
        disc(buffer, pose, dx * 140, 0, dz * 140, rx, rz, 5, new int[] {255, 255, 255}, (float) (tunnel * 0.9),
                0f);
    }

    private static void destination(BufferBuilder buffer, Matrix4f pose, double dx, double dz, double rx, double rz,
            double tunnel, double progress, double seconds) {
        // The far star swells as the lane runs out, with a slow shimmer.
        double size = 1.2 + 7 * progress * progress;
        float alpha = (float) (tunnel * (0.6 + 0.1 * Math.sin(seconds * 3)));
        disc(buffer, pose, dx * 130, 0, dz * 130, rx, rz, size * 2.6, new int[] {255, 220, 170}, alpha * 0.35f, 0f);
        disc(buffer, pose, dx * 130, 0, dz * 130, rx, rz, size, new int[] {255, 245, 225}, alpha, 0f);
    }

    /** Spin-up: the stars ahead blue-shift and stretch back toward the bow's reciprocal. */
    private static void spinUp(BufferBuilder buffer, Matrix4f pose, double dx, double dz, double rx, double rz,
            double stretch, int count) {
        for (int i = 0; i < count; i++) {
            double cone = Math.acos(1 - hash(i, 11) * 1.4);
            double around = hash(i, 12) * Math.PI * 2;
            double ahead = Math.cos(cone);
            double out = Math.sin(cone);
            double x = (dx * ahead + rx * out * Math.cos(around)) * 100;
            double y = out * Math.sin(around) * 100;
            double z = (dz * ahead + rz * out * Math.cos(around)) * 100;
            double length = stretch * stretch * (10 + 50 * hash(i, 13));
            float alpha = (float) (0.25 + 0.6 * stretch) * (float) (0.4 + 0.6 * hash(i, 14));
            int blue = (int) (180 + 75 * stretch);
            segment(buffer, pose, x, y, z, x - dx * length, y, z - dz * length, 0.15 + 0.2 * hash(i, 15),
                    new int[] {(int) (230 - 100 * stretch), (int) (235 - 40 * stretch), blue}, alpha);
        }
    }

    private static int[] colour(double pick, boolean colorSafe) {
        if (colorSafe) {
            return pick < 0.5 ? new int[] {230, 230, 255} : new int[] {255, 200, 120};
        }
        if (pick < 0.55) {
            return new int[] {170, 210, 255};
        }
        if (pick < 0.85) {
            return new int[] {235, 245, 255};
        }
        return new int[] {190, 150, 255};
    }

    /** A thin quad from one point to another, turned to face the camera at the origin. */
    private static void segment(BufferBuilder buffer, Matrix4f pose, double x0, double y0, double z0, double x1,
            double y1, double z1, double width, int[] rgb, float alpha) {
        double sx = x1 - x0;
        double sy = y1 - y0;
        double sz = z1 - z0;
        double mx = (x0 + x1) / 2;
        double my = (y0 + y1) / 2;
        double mz = (z0 + z1) / 2;
        double wx = sy * mz - sz * my;
        double wy = sz * mx - sx * mz;
        double wz = sx * my - sy * mx;
        double length = Math.sqrt(wx * wx + wy * wy + wz * wz);
        if (length < 1e-9) {
            return;
        }
        wx = wx / length * width;
        wy = wy / length * width;
        wz = wz / length * width;
        int a0 = Math.max(0, Math.min(255, (int) (alpha * 255)));
        buffer.vertex(pose, (float) (x0 - wx), (float) (y0 - wy), (float) (z0 - wz)).color(rgb[0], rgb[1], rgb[2], a0)
                .endVertex();
        buffer.vertex(pose, (float) (x0 + wx), (float) (y0 + wy), (float) (z0 + wz)).color(rgb[0], rgb[1], rgb[2], a0)
                .endVertex();
        buffer.vertex(pose, (float) (x1 + wx), (float) (y1 + wy), (float) (z1 + wz)).color(rgb[0], rgb[1], rgb[2], 0)
                .endVertex();
        buffer.vertex(pose, (float) (x1 - wx), (float) (y1 - wy), (float) (z1 - wz)).color(rgb[0], rgb[1], rgb[2], 0)
                .endVertex();
    }

    /** A soft disc facing back down the axis, as a fan of quads with a bright centre and a clear rim. */
    private static void disc(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double cz, double rx,
            double rz, double radius, int[] rgb, float alpha, float rimAlpha) {
        int segments = 24;
        int a = Math.max(0, Math.min(255, (int) (alpha * 255)));
        int rim = Math.max(0, Math.min(255, (int) (rimAlpha * 255)));
        for (int s = 0; s < segments; s++) {
            double t0 = s * Math.PI * 2 / segments;
            double t1 = (s + 1) * Math.PI * 2 / segments;
            double x0 = cx + rx * Math.cos(t0) * radius;
            double y0 = cy + Math.sin(t0) * radius;
            double z0 = cz + rz * Math.cos(t0) * radius;
            double x1 = cx + rx * Math.cos(t1) * radius;
            double y1 = cy + Math.sin(t1) * radius;
            double z1 = cz + rz * Math.cos(t1) * radius;
            buffer.vertex(pose, (float) cx, (float) cy, (float) cz).color(rgb[0], rgb[1], rgb[2], a).endVertex();
            buffer.vertex(pose, (float) cx, (float) cy, (float) cz).color(rgb[0], rgb[1], rgb[2], a).endVertex();
            buffer.vertex(pose, (float) x0, (float) y0, (float) z0).color(rgb[0], rgb[1], rgb[2], rim).endVertex();
            buffer.vertex(pose, (float) x1, (float) y1, (float) z1).color(rgb[0], rgb[1], rgb[2], rim).endVertex();
        }
    }

    /** A stable pseudo-random number in [0, 1) for a streak and a channel. */
    private static double hash(int index, int channel) {
        long h = index * 0x9E3779B97F4A7C15L + channel * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return (h >>> 11) * 0x1.0p-53;
    }
}
