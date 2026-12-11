package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.warp.WarpPalette;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * The warp tunnel and spin-up in {@code voidcraft:space}'s sky (Issue #43, ADR-0171 D9), drawn by the sky pass from
 * {@link WarpClient}'s visuals, so every window and every viewscreen hull camera, which draw the same sky, show it.
 *
 * <p>Layered, additive, all in the sky's own camera-rotation frame (the shell the stars are on): during spin-up the
 * stars ahead blue-shift and stretch past her while the coils' resonance rings close on the vanishing point; in transit
 * a corridor of spiralling subspace ribbons narrows to a bloomed vanishing point with a starburst and an anamorphic
 * flare, energy rings rush past, plasma drifts along the walls and three depths of streaks race by, while the
 * destination star swells as the lane runs out; at the end a shock ring is thrown out of the vanishing point as the
 * streaks fold back into stars. An emergency warp burns amber and red, and its field flickers. The browser prototype in
 * {@code verification/warp-visuals/prototype/index.html} is this class line for line, for judging the look without a
 * client. Nothing here reads or changes the world.
 */
final class WarpTunnel {

    /** Far streaks drawn with fancy graphics, and with fast. */
    static final int FANCY_STREAKS = 700;
    static final int FAST_STREAKS = 240;
    /** Near, fast, glowing streaks with fancy graphics, and with fast. */
    static final int FANCY_NEAR = 70;
    static final int FAST_NEAR = 24;
    static final int FANCY_RIBBONS = 14;
    static final int FAST_RIBBONS = 7;
    private static final int RIBBON_STEPS = 40;
    private static final int FAST_RIBBON_STEPS = 24;
    private static final int RINGS = 7;
    private static final int CLOUDS = 18;
    private static final int RING_SEGMENTS = 56;
    private static final int DISC_SEGMENTS = 28;
    private static final double VANISH = 220;
    private static final double FAR = 300;
    private static final double NEAR = -30;
    private static final int[] WARM = {255, 225, 175};
    private static final int[] WARM_CORE = {255, 248, 232};
    private static final int[] SHOCK_RED = {255, 80, 60};
    private static final int[] STAR_WHITE = {235, 240, 255};

    /**
     * One frame of the warp layer, every amount from {@link dev.voidcraft.client.warp.WarpVisuals}.
     *
     * @param dx direction of travel, world x
     * @param dz direction of travel, world z
     * @param tunnel how much of the sky is the tunnel, 0 to 1
     * @param stretch how far spin-up has gone, 0 to 1
     * @param exit the exit shock as the tunnel collapses, 1 falling to 0
     * @param red whether the collapse is an emergency drop-out's
     * @param emergency whether this is an emergency warp (its palette, and a field that flickers)
     * @param progress how far along the lane, 0 to 1
     * @param seconds the client clock, seconds
     * @param fancy fancy graphics
     * @param reducedMotion whether motion is reduced: everything crawls and nothing spins
     * @param palette {@link WarpPalette}'s colours for the frame
     */
    record Frame(double dx, double dz, double tunnel, double stretch, double exit, boolean red, boolean emergency,
            double progress, double seconds, boolean fancy, boolean reducedMotion, int[][] palette) {
        /** The right of the direction of travel. */
        double rx() {
            return -dz;
        }

        double rz() {
            return dx;
        }
    }

    private WarpTunnel() {
    }

    /**
     * @param pose the sky pass's pose (camera rotation only)
     * @param f the frame
     */
    static void draw(Matrix4f pose, Frame f) {
        if (f.tunnel() <= 0 && f.stretch() <= 0 && f.exit() <= 0) {
            return;
        }
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            Quads q = new Quads(buffer, pose);
            int[][] p = f.palette();
            if (f.tunnel() > 0) {
                clouds(q, f, p);
                ribbons(q, f, p, false);
                ribbons(q, f, p, true);
                rings(q, f, p);
                streaks(q, f, p);
                vanishing(q, f, p);
                destination(q, f);
            }
            if (f.stretch() > 0) {
                spinUp(q, f, p);
            }
            if (f.exit() > 0) {
                exitShock(q, f, p);
            }
        } finally {
            tesselator.end();
            RenderSystem.defaultBlendFunc();
        }
    }

    /** The tube narrows toward the vanishing point, so the walls read as a corridor, not a cylinder. */
    static double tubeRadius(double along) {
        return 9 + 27 * Math.pow(1 - WarpPalette.clamp01(along / FAR), 1.25);
    }

    // -------------------------------------------------------------------------------------------------------------
    // Layers

    private static void streaks(Quads q, Frame f, int[][] p) {
        int far = f.fancy() ? FANCY_STREAKS : FAST_STREAKS;
        int near = f.fancy() ? FANCY_NEAR : FAST_NEAR;
        double motion = f.reducedMotion() ? 0.12 : 1;
        // Speed and length follow the field: full in transit, folding back into points as it collapses.
        double fold = Math.pow(f.tunnel(), 1.5);
        double span = FAR - NEAR;
        double[] head = new double[3];
        double[] tail = new double[3];
        for (int i = 0; i < far + near; i++) {
            boolean close = i >= far;
            double angle = WarpPalette.hash(i, 1) * Math.PI * 2;
            double radius = close ? 2.5 + 26 * WarpPalette.hash(i, 2) : 5 + 28 * Math.pow(WarpPalette.hash(i, 2), 0.8);
            double speed = (close ? 420 : 180 + 140 * WarpPalette.hash(i, 4)) * motion * (0.35 + 0.65 * f.tunnel())
                    * (1 + 0.35 * f.progress());
            double along = FAR - mod(WarpPalette.hash(i, 3) * span + f.seconds() * speed, span);
            double length = ((close ? 40 + 70 * WarpPalette.hash(i, 5) : 10 + 34 * WarpPalette.hash(i, 5)) * motion
                    + 1.5) * fold;
            double appear = WarpPalette.smooth(FAR, FAR - 90, along) * WarpPalette.smooth(NEAR, NEAR + 25, along);
            double alpha = f.tunnel() * appear * (0.45 + 0.55 * WarpPalette.hash(i, 6)) * (close ? 1 : 0.8);
            double pick = WarpPalette.hash(i, 7);
            int[] tint = pick < 0.6 ? p[1] : pick < 0.85 ? p[2] : p[4];
            at(f, along, angle, radius, head);
            at(f, along + length, angle, radius, tail);
            double width = close ? 0.1 + 0.16 * WarpPalette.hash(i, 8) : 0.05 + 0.1 * WarpPalette.hash(i, 8);
            if (close || f.fancy()) {
                q.segment(head, tail, width * 3.2, tint, tint, alpha * 0.14);
            }
            q.segment(head, tail, width, p[0], tint, alpha);
        }
    }

    private static void ribbons(Quads q, Frame f, int[][] p, boolean sheath) {
        int count = f.fancy() ? FANCY_RIBBONS : FAST_RIBBONS;
        int steps = f.fancy() ? RIBBON_STEPS : FAST_RIBBON_STEPS;
        double motion = f.reducedMotion() ? 0.15 : 1;
        double spin = f.seconds() * 0.55 * motion;
        double flow = f.seconds() * 9 * motion;
        double half = sheath ? 0.34 : 0.07;
        double[] a0 = new double[3];
        double[] a1 = new double[3];
        double[] b0 = new double[3];
        double[] b1 = new double[3];
        for (int k = 0; k < count; k++) {
            double base = (double) k / count * Math.PI * 2 + WarpPalette.hash(k, 21) * 0.4;
            double twist = (k % 2 == 0 ? 1 : -1) * (0.012 + 0.008 * WarpPalette.hash(k, 22));
            int[] colour = k % 3 == 0 ? p[3] : k % 3 == 1 ? p[2] : p[1];
            // An unstable emergency field flickers.
            double flicker = f.emergency()
                    ? 0.65 + 0.35 * Math.sin(f.seconds() * (23 + 9 * WarpPalette.hash(k, 23)) + k) : 1;
            int[] prevColour = null;
            double prevAlpha = 0;
            for (int j = 0; j <= steps; j++) {
                double along = -10 + (double) j / steps * (FAR - 30);
                double angle = base + twist * along + spin;
                double radius = tubeRadius(along) + 1.6 * Math.sin(along * 0.05 + k * 1.3 + f.seconds() * 2 * motion);
                double pulse = Math.pow(0.5 + 0.5 * Math.sin(along * 0.06 + flow + k * 1.7), 3);
                double fade = WarpPalette.smooth(-10, 22, along) * WarpPalette.smooth(FAR - 20, FAR - 90, along);
                double alpha = f.tunnel() * fade * flicker * (sheath ? 0.035 : 0.06 + 0.5 * pulse);
                int[] c = sheath ? colour : WarpPalette.mix(colour, p[0], pulse * 0.6);
                at(f, along, angle - half, radius, b0);
                at(f, along, angle + half, radius, b1);
                if (prevColour != null) {
                    q.vertex(a0, prevColour, prevAlpha);
                    q.vertex(a1, prevColour, prevAlpha);
                    q.vertex(b1, c, alpha);
                    q.vertex(b0, c, alpha);
                }
                System.arraycopy(b0, 0, a0, 0, 3);
                System.arraycopy(b1, 0, a1, 0, 3);
                prevColour = c;
                prevAlpha = alpha;
            }
        }
    }

    private static void rings(Quads q, Frame f, int[][] p) {
        double motion = f.reducedMotion() ? 0.1 : 1;
        double span = FAR + 20;
        for (int m = 0; m < RINGS; m++) {
            double along = FAR - mod(f.seconds() * 170 * motion * (0.4 + 0.6 * f.tunnel()) + m * span / RINGS, span);
            if (along < -8) {
                continue;
            }
            double appear = WarpPalette.smooth(FAR, FAR - 120, along) * WarpPalette.smooth(-8, 30, along);
            double r = tubeRadius(along) * 0.97;
            int[] c = m % 2 == 0 ? p[1] : p[4];
            ring(q, f, along, r, 0.5 + along * 0.004, c, f.tunnel() * appear * 0.75);
            ring(q, f, along, r, 2.5 + along * 0.012, c, f.tunnel() * appear * 0.13);
        }
    }

    private static void clouds(Quads q, Frame f, int[][] p) {
        double motion = f.reducedMotion() ? 0.1 : 1;
        double[] centre = new double[3];
        for (int i = 0; i < CLOUDS; i++) {
            double along = FAR - mod(WarpPalette.hash(i, 31) * FAR + f.seconds() * 70 * motion, FAR);
            double angle = WarpPalette.hash(i, 32) * Math.PI * 2 + f.seconds() * 0.2 * motion;
            double off = tubeRadius(along) * (0.55 + 0.3 * WarpPalette.hash(i, 33));
            at(f, along, angle, off, centre);
            int[] c = WarpPalette.hash(i, 34) < 0.5 ? p[3] : p[4];
            double appear = WarpPalette.smooth(FAR, FAR - 100, along) * WarpPalette.smooth(0, 40, along);
            disc(q, f, centre, 14 + 22 * WarpPalette.hash(i, 35), c, f.tunnel() * appear * 0.07);
        }
    }

    private static void vanishing(Quads q, Frame f, int[][] p) {
        double[] centre = new double[3];
        at(f, VANISH, 0, 0, centre);
        double throb = 0.85 + 0.15 * Math.sin(f.seconds() * 5.3);
        double t = f.tunnel();
        disc(q, f, centre, 80, p[3], t * 0.16);
        disc(q, f, centre, 30, p[2], t * 0.38);
        disc(q, f, centre, 11 * throb, p[1], t * 0.8);
        disc(q, f, centre, 4.5 * throb, p[0], t);
        starburst(q, f, centre, p[1], t * 0.3, f.seconds() * (f.reducedMotion() ? 0.02 : 0.12));
        flare(q, f, centre, 190, 1.8, p[1], t * 0.5);
        flare(q, f, centre, 70, 0.6, p[0], t * 0.85);
    }

    private static void destination(Quads q, Frame f) {
        // The far star swells as the lane runs out.
        double p = f.progress();
        double[] centre = new double[3];
        at(f, VANISH - 10, 0, 0, centre);
        double size = 1.4 + 11 * p * p;
        disc(q, f, centre, size * 3, WARM, f.tunnel() * 0.3 * (0.4 + p));
        disc(q, f, centre, size, WARM_CORE, f.tunnel() * (0.5 + 0.5 * p));
        if (p > 0.6) {
            flare(q, f, centre, 40 + 160 * (p - 0.6), 0.9, WARM, f.tunnel() * (p - 0.6) * 1.8);
        }
    }

    private static void spinUp(Quads q, Frame f, int[][] p) {
        double s = f.stretch();
        int count = f.fancy() ? 460 : 170;
        double[] star = new double[3];
        double[] tail = new double[3];
        // The stars ahead blue-shift and stretch back past her.
        int[] tint = WarpPalette.mix(STAR_WHITE, p[2], s);
        for (int i = 0; i < count; i++) {
            double cone = Math.acos(1 - WarpPalette.hash(i, 11) * 1.5);
            double around = WarpPalette.hash(i, 12) * Math.PI * 2;
            double ahead = Math.cos(cone);
            double out = Math.sin(cone);
            star[0] = (f.dx() * ahead + f.rx() * out * Math.cos(around)) * 100;
            star[1] = out * Math.sin(around) * 100;
            star[2] = (f.dz() * ahead + f.rz() * out * Math.cos(around)) * 100;
            double length = Math.pow(s, 2.2) * (10 + 70 * WarpPalette.hash(i, 13));
            double alpha = (0.25 + 0.7 * s) * (0.4 + 0.6 * WarpPalette.hash(i, 14));
            tail[0] = star[0] - f.dx() * length;
            tail[1] = star[1];
            tail[2] = star[2] - f.dz() * length;
            double width = 0.15 + 0.2 * WarpPalette.hash(i, 15);
            if (f.fancy()) {
                q.segment(star, tail, width * 4, tint, tint, alpha * 0.15);
            }
            q.segment(star, tail, width, p[0], tint, alpha);
        }
        // The coils' resonance: rings drawn in to the vanishing point, faster and faster.
        double[] centre = new double[3];
        at(f, VANISH, 0, 0, centre);
        double rate = 0.45 + 3.6 * s * s;
        double motion = f.reducedMotion() ? 0.2 : 1;
        for (int m = 0; m < 4; m++) {
            double phase = mod(f.seconds() * rate * motion + m / 4.0, 1);
            double r = 4 + 110 * Math.pow(1 - phase, 1.6);
            ring(q, f, VANISH, r, 0.8 + 2 * (1 - phase), p[1], s * 0.6 * phase);
        }
        disc(q, f, centre, 40 * s, p[2], 0.22 * s);
        disc(q, f, centre, 2 + 13 * s * s * s, p[0], s);
        if (s > 0.6) {
            flare(q, f, centre, 260 * (s - 0.6) / 0.4, 1.2, p[1], (s - 0.6) * 1.6);
        }
    }

    private static void exitShock(Quads q, Frame f, int[][] p) {
        double e = f.exit();
        int[] c = f.red() ? SHOCK_RED : p[1];
        double[] centre = new double[3];
        at(f, VANISH, 0, 0, centre);
        double grow = 1 - e;
        ring(q, f, VANISH, 6 + 300 * Math.pow(grow, 0.6), 3 + 16 * grow, c, e * 0.7);
        ring(q, f, VANISH, 4 + 160 * Math.pow(grow, 0.8), 1 + 4 * grow, f.red() ? c : p[0], e * 0.9);
        disc(q, f, centre, 50 * e, c, e * 0.5);
        flare(q, f, centre, 320 * e, 2.2 * e, c, e * 0.7);
    }

    // -------------------------------------------------------------------------------------------------------------
    // Primitives

    /** A point in the tunnel's frame: along the axis, then round it at a radius (0 is straight up from the right). */
    private static void at(Frame f, double along, double angle, double radius, double[] out) {
        double side = Math.cos(angle) * radius;
        out[0] = f.dx() * along + f.rx() * side;
        out[1] = Math.sin(angle) * radius;
        out[2] = f.dz() * along + f.rz() * side;
    }

    /** A soft disc facing down the axis: bright at its centre, clear at its rim. */
    private static void disc(Quads q, Frame f, double[] c, double radius, int[] rgb, double alpha) {
        if (alpha <= 0 || radius <= 0) {
            return;
        }
        double[] e0 = new double[3];
        double[] e1 = new double[3];
        for (int s = 0; s < DISC_SEGMENTS; s++) {
            double t0 = s * Math.PI * 2 / DISC_SEGMENTS;
            double t1 = (s + 1) * Math.PI * 2 / DISC_SEGMENTS;
            rim(f, c, t0, radius, e0);
            rim(f, c, t1, radius, e1);
            q.vertex(c, rgb, alpha);
            q.vertex(c, rgb, alpha);
            q.vertex(e0, rgb, 0);
            q.vertex(e1, rgb, 0);
        }
    }

    /** A ring facing down the axis, bright along its middle and clear at both edges. */
    private static void ring(Quads q, Frame f, double along, double radius, double half, int[] rgb, double alpha) {
        if (alpha <= 0) {
            return;
        }
        double[] i0 = new double[3];
        double[] i1 = new double[3];
        double[] m0 = new double[3];
        double[] m1 = new double[3];
        double[] o0 = new double[3];
        double[] o1 = new double[3];
        double inner = Math.max(0, radius - half);
        for (int s = 0; s < RING_SEGMENTS; s++) {
            double t0 = s * Math.PI * 2 / RING_SEGMENTS;
            double t1 = (s + 1) * Math.PI * 2 / RING_SEGMENTS;
            at(f, along, t0, inner, i0);
            at(f, along, t1, inner, i1);
            at(f, along, t0, radius, m0);
            at(f, along, t1, radius, m1);
            at(f, along, t0, radius + half, o0);
            at(f, along, t1, radius + half, o1);
            q.vertex(i0, rgb, 0);
            q.vertex(i1, rgb, 0);
            q.vertex(m1, rgb, alpha);
            q.vertex(m0, rgb, alpha);
            q.vertex(m0, rgb, alpha);
            q.vertex(m1, rgb, alpha);
            q.vertex(o1, rgb, 0);
            q.vertex(o0, rgb, 0);
        }
    }

    /** Rays from a centre, tapering to nothing, slowly turning; each flickers on its own. */
    private static void starburst(Quads q, Frame f, double[] c, int[] rgb, double alpha, double turn) {
        int rays = 12;
        double[] b0 = new double[3];
        double[] b1 = new double[3];
        double[] tip = new double[3];
        for (int i = 0; i < rays; i++) {
            double angle = turn + i * Math.PI * 2 / rays + WarpPalette.hash(i, 41) * 0.3;
            double length = 40 + 70 * WarpPalette.hash(i, 42)
                    * (0.75 + 0.25 * Math.sin(f.seconds() * (2 + 3 * WarpPalette.hash(i, 43)) + i));
            rim(f, c, angle - 0.035, 3, b0);
            rim(f, c, angle + 0.035, 3, b1);
            rim(f, c, angle, length, tip);
            q.vertex(c, rgb, alpha);
            q.vertex(b0, rgb, alpha);
            q.vertex(tip, rgb, 0);
            q.vertex(b1, rgb, alpha);
        }
    }

    /** An anamorphic streak across the view through a centre: brightest in the middle, gone at both ends. */
    private static void flare(Quads q, Frame f, double[] c, double halfLength, double halfHeight, int[] rgb,
            double alpha) {
        if (alpha <= 0 || halfLength <= 0) {
            return;
        }
        double a = Math.min(1, alpha);
        double[] lo = {c[0], c[1] - halfHeight, c[2]};
        double[] hi = {c[0], c[1] + halfHeight, c[2]};
        double[] tipHi = new double[3];
        double[] tipLo = new double[3];
        for (int dir = -1; dir <= 1; dir += 2) {
            double tx = c[0] + f.rx() * dir * halfLength;
            double tz = c[2] + f.rz() * dir * halfLength;
            tipHi[0] = tx;
            tipHi[1] = c[1] + halfHeight * 0.2;
            tipHi[2] = tz;
            tipLo[0] = tx;
            tipLo[1] = c[1] - halfHeight * 0.2;
            tipLo[2] = tz;
            q.vertex(lo, rgb, a);
            q.vertex(hi, rgb, a);
            q.vertex(tipHi, rgb, 0);
            q.vertex(tipLo, rgb, 0);
        }
    }

    /** A point on a circle facing down the axis round a centre. */
    private static void rim(Frame f, double[] c, double angle, double radius, double[] out) {
        out[0] = c[0] + f.rx() * Math.cos(angle) * radius;
        out[1] = c[1] + Math.sin(angle) * radius;
        out[2] = c[2] + f.rz() * Math.cos(angle) * radius;
    }

    private static double mod(double value, double span) {
        double m = value % span;
        return m < 0 ? m + span : m;
    }

    /** The QUADS buffer with the pose, and the two quad shapes every layer is built from. */
    private record Quads(BufferBuilder buffer, Matrix4f pose) {

        void vertex(double[] p, int[] rgb, double alpha) {
            buffer.vertex(pose, (float) p[0], (float) p[1], (float) p[2]).color(rgb[0], rgb[1], rgb[2],
                    WarpPalette.byteOf(alpha)).endVertex();
        }

        /** A thin quad from one point to another, turned to face the camera at the origin, fading to its end. */
        void segment(double[] p0, double[] p1, double width, int[] c0, int[] c1, double alpha) {
            double sx = p1[0] - p0[0];
            double sy = p1[1] - p0[1];
            double sz = p1[2] - p0[2];
            double mx = (p0[0] + p1[0]) / 2;
            double my = (p0[1] + p1[1]) / 2;
            double mz = (p0[2] + p1[2]) / 2;
            double wx = sy * mz - sz * my;
            double wy = sz * mx - sx * mz;
            double wz = sx * my - sy * mx;
            double length = Math.sqrt(wx * wx + wy * wy + wz * wz);
            if (length < 1e-9 || alpha <= 0) {
                return;
            }
            wx = wx / length * width;
            wy = wy / length * width;
            wz = wz / length * width;
            int a = WarpPalette.byteOf(alpha);
            buffer.vertex(pose, (float) (p0[0] - wx), (float) (p0[1] - wy), (float) (p0[2] - wz))
                    .color(c0[0], c0[1], c0[2], a).endVertex();
            buffer.vertex(pose, (float) (p0[0] + wx), (float) (p0[1] + wy), (float) (p0[2] + wz))
                    .color(c0[0], c0[1], c0[2], a).endVertex();
            buffer.vertex(pose, (float) (p1[0] + wx), (float) (p1[1] + wy), (float) (p1[2] + wz))
                    .color(c1[0], c1[1], c1[2], 0).endVertex();
            buffer.vertex(pose, (float) (p1[0] - wx), (float) (p1[1] - wy), (float) (p1[2] - wz))
                    .color(c1[0], c1[1], c1[2], 0).endVertex();
        }
    }
}
