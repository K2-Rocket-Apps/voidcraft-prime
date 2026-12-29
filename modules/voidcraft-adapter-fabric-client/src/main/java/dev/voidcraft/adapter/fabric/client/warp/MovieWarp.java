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
 * The normal warp of the Voidcraft bridge demo's Movie, drawn in {@code voidcraft:space}'s sky pass for her crew, so
 * every window shows it. Its three moments, each worked out from a clock {@link dev.voidcraft.client.warp.WarpVisuals}
 * keeps from the server's records:
 *
 * <ul>
 *   <li><b>The bow.</b> Through the 3 s spin-up space is a net of strings round her, pulled tight forward like a drawn
 *   bow; it snaps as the bubble forms, and the strings whip, a pulse running off ahead.</li>
 *   <li><b>Warp space.</b> The whole sky: a deep blue dark, long blue and violet clouds streaming back past her, and
 *   four depths of light streaks pouring past on every side, with a glow far ahead where she is going. The Movie's own
 *   sky shader, evaluated at the vertices of a shell round the camera.</li>
 *   <li><b>The catch.</b> As she drops out, a net spread ahead of her bow catches her: it bulges forward, springs back
 *   and settles, while the trail she came down fades behind her.</li>
 * </ul>
 *
 * <p>Additive light over the stars, but the shell itself is drawn over them with ordinary blending: in warp space no
 * star shows. Everything is in the sky pass's camera-rotation frame, the axis of travel horizontal. Nothing here reads
 * or changes the world.
 */
final class MovieWarp {

    private static final double SHELL = 120;
    private static final int AROUND = 72;
    private static final int POLAR = 48;
    private static final int FAST_AROUND = 40;
    private static final int FAST_POLAR = 28;
    /** One unit of the Movie's net, sky metres: the net round her is about this wide. */
    private static final double NET = 9;
    private static final int BOW_STRINGS = 40;
    private static final int BOW_STEPS = 44;
    private static final int BOW_RINGS = 9;
    private static final int RING_STEPS = 64;
    private static final int NET_SPOKES = 36;
    private static final int NET_STEPS = 30;
    private static final int NET_RINGS = 8;
    private static final double FAR = 280;
    private static final float[] AMBER = {1f, 0.55f, 0.2f};
    private static final float[] BLUE = {0.5f, 0.78f, 1f};
    private static final float[] CATCH_BLUE = {0.55f, 0.8f, 1f};
    private static final float[] CATCH_AMBER = {1f, 0.62f, 0.3f};
    private static final float[] TRAIL = {1f, 0.78f, 0.5f};

    /**
     * One frame.
     *
     * @param dx direction of travel, world x
     * @param dz direction of travel, world z
     * @param space how much of the sky is warp space, 0 to 1
     * @param snap seconds from the snap, NaN when no bow is drawn
     * @param caught seconds from the drop-out, NaN when no net is catching her
     * @param seconds the clock, seconds
     * @param fancy fancy graphics
     * @param reducedMotion whether motion is reduced: the clouds and streaks crawl, the strings do not whip
     */
    record Frame(double dx, double dz, double space, double snap, double caught, double seconds, boolean fancy,
            boolean reducedMotion) {
        double rx() {
            return -dz;
        }

        double rz() {
            return dx;
        }

        boolean active() {
            return space > 0 || !Double.isNaN(snap) || !Double.isNaN(caught);
        }
    }

    private MovieWarp() {
    }

    static void draw(Matrix4f pose, Frame f) {
        if (!f.active()) {
            return;
        }
        Tesselator tesselator = Tesselator.getInstance();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        // The shell is seen from inside, and the strings from both sides.
        RenderSystem.disableCull();
        try {
            if (f.space() > 0) {
                RenderSystem.defaultBlendFunc();
                Quads q = Quads.begin(tesselator, pose);
                shell(q, f);
                tesselator.end();
            }
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            Quads q = Quads.begin(tesselator, pose);
            if (f.space() > 0) {
                streaks(q, f);
                glow(q, f);
            }
            Basis aboard = Basis.aboard(f);
            if (!Double.isNaN(f.snap())) {
                bow(q, aboard, f.snap(), f.reducedMotion());
            }
            if (!Double.isNaN(f.caught())) {
                net(q, aboard, f.caught(), f.reducedMotion(), FAR / NET);
            }
            q.end(tesselator);
        } finally {
            // Whatever happened above, the shared buffer is left closed.
            Quads.close(tesselator.getBuilder());
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableCull();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Warp space

    /** The sky: the Movie's warp-space shader at each vertex of a shell round the camera. */
    private static void shell(Quads q, Frame f) {
        int around = f.fancy() ? AROUND : FAST_AROUND;
        int polar = f.fancy() ? POLAR : FAST_POLAR;
        double t = time(f);
        float[][] colour = new float[(around + 1) * (polar + 1)][];
        double[][] point = new double[(around + 1) * (polar + 1)][];
        for (int j = 0; j <= polar; j++) {
            double theta = Math.PI * j / polar;
            for (int i = 0; i <= around; i++) {
                double phi = Math.PI * 2 * i / around;
                double x = Math.sin(theta) * Math.sin(phi);
                double y = Math.sin(theta) * Math.cos(phi);
                double z = Math.cos(theta);
                int n = j * (around + 1) + i;
                colour[n] = warpSpace(x, y, z, t);
                point[n] = world(f, x * SHELL, y * SHELL, z * SHELL);
            }
        }
        float alpha = (float) Math.min(1, f.space());
        for (int j = 0; j < polar; j++) {
            for (int i = 0; i < around; i++) {
                int a = j * (around + 1) + i;
                int b = a + 1;
                int c = a + around + 2;
                int d = a + around + 1;
                q.vertex(point[a], colour[a], alpha);
                q.vertex(point[b], colour[b], alpha);
                q.vertex(point[c], colour[c], alpha);
                q.vertex(point[d], colour[d], alpha);
            }
        }
    }

    /**
     * The Movie's warp-space colour in a direction (x right, y up, z ahead), without its streaks and its glow ahead,
     * which are drawn as light of their own.
     */
    static float[] warpSpace(double x, double y, double z, double t) {
        double r = Math.max(Math.hypot(x, y), 1e-3);
        double zr = z / r;
        double yy = Math.signum(zr) * Math.log(1 + Math.abs(zr)) * 1.6;
        double cx = x / r;
        double cy = y / r;
        double n = noise(cx * 1.6, cy * 1.6, yy * 0.45 + t * 0.5) * 0.6
                + noise(cx * 3.7 + 7, cy * 3.7 + 7, yy + t * 0.9) * 0.4;
        double m = noise(cx * 1.1 + 3, cy * 1.1 + 3, yy * 0.25 + t * 0.22);
        double k = smooth(0.35, 0.7, m);
        double cloud = Math.pow(n, 2.6) * 1.5;
        double hi = Math.pow(Math.max(n - 0.52, 0) * 2, 2) * 1.6;
        double red = 0.004 + (0.02 + (0.20 - 0.02) * k) * cloud + 0.03 * hi;
        double green = 0.010 + (0.10 + (0.05 - 0.10) * k) * cloud + 0.30 * hi;
        double blue = 0.030 + (0.30 + (0.34 - 0.30) * k) * cloud + 0.42 * hi;
        // Dimmer straight ahead and straight behind, where the stream comes from and goes.
        double axis = 1 + (0.35 - 1) * Math.pow(Math.abs(z), 40);
        return new float[] {tone(red * axis), tone(green * axis), tone(blue * axis)};
    }

    /** Four depths of light pouring back past her: the Movie's streak layers, one strip a streak. */
    private static void streaks(Quads q, Frame f) {
        double t = time(f);
        double[] head = new double[3];
        double[] tail = new double[3];
        int layers = f.fancy() ? 4 : 2;
        for (int layer = 0; layer < layers; layer++) {
            int columns = 34 + layer * 41;
            for (int id = 0; id < columns; id++) {
                double h = hash1(id + layer * 91.0);
                double g = hash1(id * 1.7 + layer * 13.0);
                if (g < 0.42) {
                    continue;
                }
                double k = 0.10 + 0.16 * h;
                double phase = t * (0.35 + 0.7 * h) + h * 17;
                double exponent = 5 + 9 * g;
                double phi = (id + 0.5) / columns * Math.PI * 2;
                double sx = Math.sin(phi);
                double sy = Math.cos(phi);
                double halfAngle = (0.05 + 0.13 * g) / columns * Math.PI * 2;
                float[] tint = mix(new float[] {0.16f, 0.5f, 1f}, new float[] {0.85f, 0.95f, 1f}, (float) h);
                double weight = (1.1 - 0.16 * layer) * 0.95 * f.space();
                double span = 3.0 / (exponent * k);
                // Heads where the phase is a whole number, every 1/k along z (z being ahead over out).
                double zMax = 9;
                for (long head0 = (long) Math.ceil(-zMax * k + phase); head0 <= Math.floor(zMax * k + phase);
                        head0++) {
                    double zHead = (head0 - phase) / k;
                    double z0 = zHead - 0.012 / k;
                    double z1 = zHead - span;
                    double pieces = 3;
                    for (int piece = 0; piece < pieces; piece++) {
                        double za = z0 + (z1 - z0) * piece / pieces;
                        double zb = z0 + (z1 - z0) * (piece + 1) / pieces;
                        double sa = 1 - (zHead - za) * k;
                        double sb = 1 - (zHead - zb) * k;
                        double ra = 1 / Math.sqrt(1 + za * za);
                        double rb = 1 / Math.sqrt(1 + zb * zb);
                        double aa = weight * Math.pow(sa, exponent) * smooth(0.03, 0.4, ra);
                        double ab = weight * Math.pow(sb, exponent) * smooth(0.03, 0.4, rb);
                        if (aa < 0.01 && ab < 0.01) {
                            continue;
                        }
                        onShell(f, sx, sy, za, head);
                        onShell(f, sx, sy, zb, tail);
                        double width = SHELL * halfAngle * (ra + rb) / 2;
                        q.ribbon(head, tail, width, tint, aa * 0.55, tint, ab * 0.55);
                        q.ribbon(head, tail, width * 0.3, WHITE, aa * 0.6, tint, ab * 0.5);
                    }
                }
            }
        }
    }

    private static final float[] WHITE = {1f, 1f, 1f};

    /** The glow far ahead, where the stream comes from. */
    private static void glow(Quads q, Frame f) {
        double[] ahead = world(f, 0, 0, SHELL * 0.98);
        q.disc(f, ahead, SHELL * 1.1, new float[] {0.12f, 0.3f, 0.8f}, 0.32 * f.space());
        q.disc(f, ahead, SHELL * 0.28, new float[] {0.55f, 0.75f, 1f}, 0.55 * f.space());
        q.disc(f, ahead, SHELL * 0.06, new float[] {0.9f, 0.95f, 1f}, 0.7 * f.space());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The bow and the snap

    /**
     * The drawn bow: strings from just behind her to a point well ahead, pulled in toward it as the tension rises; at
     * the snap they whip and a pulse runs off along them. The Movie's {@code P.net}, mode 0.
     */
    private static void bow(Quads q, Basis o, double k, boolean reducedMotion) {
        double tension = k < 0 ? Math.pow(smooth(-1.7, -0.05, k), 1.3) : Math.exp(-k * 2.4) * Math.cos(k * 9) * 0.55;
        double ga = 0.72 * (k > 0 ? 0.75 : 1);
        double whip = reducedMotion ? 0 : 1;
        double[] a = new double[3];
        double[] b = new double[3];
        double[] pa = new double[3];
        double[] pb = new double[3];
        for (int s = 0; s < BOW_STRINGS; s++) {
            double angle = Math.PI * 2 * s / BOW_STRINGS;
            for (int j = 0; j < BOW_STEPS; j++) {
                double u0 = (double) j / BOW_STEPS;
                double u1 = (double) (j + 1) / BOW_STEPS;
                bowPoint(u0, angle, tension, k, whip, a);
                bowPoint(u1, angle, tension, k, whip, b);
                double g0 = bowGlow(a[2], k, false) * ga;
                double g1 = bowGlow(b[2], k, false) * ga;
                string(q, o, a, b, g0, g1, 0.0052, k, BLUE, AMBER, pa, pb);
            }
        }
        for (int r = 0; r < BOW_RINGS; r++) {
            double u = (r + 0.5) / BOW_RINGS;
            for (int j = 0; j < RING_STEPS; j++) {
                double an0 = Math.PI * 2 * j / RING_STEPS;
                double an1 = Math.PI * 2 * (j + 1) / RING_STEPS;
                bowPoint(u, an0, tension, k, whip, a);
                bowPoint(u, an1, tension, k, whip, b);
                double g0 = bowGlow(a[2], k, true) * ga;
                double g1 = bowGlow(b[2], k, true) * ga;
                string(q, o, a, b, g0, g1, 0.0040, k, BLUE, AMBER, pa, pb);
            }
        }
    }

    /** A point on the bow's string at {@code u} (0 behind her, 1 the point ahead), in net units. */
    static void bowPoint(double u, double angle, double tension, double k, double whip, double[] out) {
        double z = -2.6 + u * 14.6;
        z = z > 0 ? 12 * Math.pow(z / 12, 1 + 1.5 * Math.max(tension, 0)) : z * (1 + 0.7 * tension);
        double pull = z > 0 ? 1 + (Math.pow(clamp(1 - z / 12), 1.15) - 1) * tension
                : 1 + tension * 0.10 * z * z * 0.4;
        double w = k > 0 ? whip * Math.exp(-k * 1.7) * 0.42 * Math.sin(z * 1.7 - k * 24 + angle * 3)
                * smooth(-2.6, 0, z) * smooth(12, 7, z) : 0;
        out[0] = Math.cos(angle) * (0.92 * pull + w);
        out[1] = Math.sin(angle) * (0.80 * pull + w);
        out[2] = z;
    }

    /** How bright the bow is at depth {@code z}: growing outward from her as it is drawn, a pulse running off after. */
    static double bowGlow(double z, double k, boolean ring) {
        double g;
        if (k <= 0) {
            double reach = smooth(-2.7, -1.1, k) * 15;
            double tension = Math.pow(smooth(-1.7, -0.05, k), 1.3);
            g = smooth(reach, reach - 3, Math.abs(z)) * (0.26 + 0.50 * tension * tension);
        } else {
            g = 0.95 * Math.exp(-k * 1.9) + 2.2 * Math.exp(-Math.abs(z - k * 34) * 0.55) * Math.exp(-k * 1.2);
        }
        g *= smooth(12.2, 10, z) * smooth(-3.6, -1.6, z);
        return ring ? g * 0.75 : g;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The catch

    /**
     * The net ahead of her bow as she drops out: it bulges forward with her, springs back and settles, the rim
     * wrapped back round her. The Movie's {@code P.net}, mode 1, and the trail she came down.
     */
    private static void net(Quads q, Basis o, double qq, boolean reducedMotion, double trailUnits) {
        double push = qq <= 0 ? 0 : 2.5 * Math.exp(-qq * 1.9) * Math.sin(qq * 6.4);
        double wave = reducedMotion ? 0 : 1;
        double[] a = new double[3];
        double[] b = new double[3];
        double[] pa = new double[3];
        double[] pb = new double[3];
        for (int s = 0; s < NET_SPOKES; s++) {
            double angle = Math.PI * 2 * s / NET_SPOKES;
            for (int j = 0; j < NET_STEPS; j++) {
                double u0 = (double) j / NET_STEPS;
                double u1 = (double) (j + 1) / NET_STEPS;
                netPoint(u0, angle, push, qq, wave, a);
                netPoint(u1, angle, push, qq, wave, b);
                string(q, o, a, b, netGlow(u0, qq, false), netGlow(u1, qq, false), 0.0052, qq, CATCH_BLUE,
                        CATCH_AMBER, pa, pb);
            }
        }
        for (int r = 0; r < NET_RINGS; r++) {
            double u = (r + 0.5) / NET_RINGS;
            for (int j = 0; j < RING_STEPS; j++) {
                netPoint(u, Math.PI * 2 * j / RING_STEPS, push, qq, wave, a);
                netPoint(u, Math.PI * 2 * (j + 1) / RING_STEPS, push, qq, wave, b);
                double g = netGlow(u, qq, true);
                string(q, o, a, b, g, g, 0.0040, qq, CATCH_BLUE, CATCH_AMBER, pa, pb);
            }
        }
        // The trail she came down, behind her, fading.
        double[] from = o.point(0, 0, -Math.min(60, trailUnits));
        double[] to = o.point(0, 0, -0.5);
        if (qq < 0 && qq > -0.3) {
            q.ribbon(from, to, o.scale() * 0.2, TRAIL, 0, TRAIL, 0.9);
        } else if (qq >= 0) {
            double e = Math.exp(-qq * 4);
            q.ribbon(from, to, o.scale() * 0.16, TRAIL, 0, TRAIL, e * 0.8);
        }
    }

    /** A point on the net at {@code u} out from its middle, in net units, the net's middle just ahead of her bow. */
    static void netPoint(double u, double angle, double push, double qq, double wave, double[] out) {
        double rr = 0.05 + u * 3.4;
        double b = push * (0.55 + 0.45 / (1 + rr * rr * 1.6)) - rr * rr * (0.34
                + 0.30 * Math.exp(-Math.max(qq, 0) * 1.6));
        double w = qq > 0 ? wave * 0.26 * Math.exp(-qq * 1.5) * Math.sin(rr * 5.2 - qq * 19) * smooth(0, 0.6, rr) : 0;
        out[0] = Math.cos(angle) * rr;
        out[1] = Math.sin(angle) * rr;
        out[2] = 0.95 + b + w;
    }

    static double netGlow(double u, double qq, boolean ring) {
        double g = smooth(-0.5, -0.05, qq) * Math.exp(-Math.max(qq, 0) * 1.5) * smooth(1, 0.35, u)
                * (0.38 + 1.5 * Math.exp(-Math.abs(u * 3.4 - qq * 4.6) * 1.6));
        return g * (ring ? 1.25 : 0.55);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Shared

    /**
     * One piece of string from net-unit points {@code a} to {@code b}: a coloured glow and a white core, amber behind
     * her turning blue ahead, as the Movie's net shader shades it. Its width is a fixed angle, so it reads the same
     * near and far.
     */
    private static void string(Quads q, Basis o, double[] a, double[] b, double g0, double g1, double angular,
            double clock, float[] ahead, float[] behind, double[] pa, double[] pb) {
        if (g0 < 0.004 && g1 < 0.004) {
            return;
        }
        o.place(a, pa);
        o.place(b, pb);
        double d0 = Math.sqrt(pa[0] * pa[0] + pa[1] * pa[1] + pa[2] * pa[2]);
        double d1 = Math.sqrt(pb[0] * pb[0] + pb[1] * pb[1] + pb[2] * pb[2]);
        double fat = 1 + 1.2 * Math.exp(-Math.abs(clock) * 4);
        double width = angular * (d0 + d1) / 2 * fat * 1.6;
        float[] c0 = mix(behind, ahead, (float) smooth(-1, 4, a[2]));
        float[] c1 = mix(behind, ahead, (float) smooth(-1, 4, b[2]));
        double a0 = 1 - Math.exp(-g0 * 1.5);
        double a1 = 1 - Math.exp(-g1 * 1.5);
        q.ribbon(pa, pb, width * 1.7, c0, a0 * 0.55, c1, a1 * 0.55);
        q.ribbon(pa, pb, width * 0.45, WHITE, a0 * 0.75, WHITE, a1 * 0.75);
    }

    /**
     * Where a net is drawn: its middle, camera-relative, the horizontal direction of travel and one net unit in
     * metres. Net units are x right, y up, z ahead.
     */
    record Basis(double ox, double oy, double oz, double dx, double dz, double scale) {

        /** Aboard, in the sky: the net round her, its middle a little ahead of the camera. */
        static Basis aboard(Frame f) {
            return new Basis(f.dx() * 0.56 * NET, 0, f.dz() * 0.56 * NET, f.dx(), f.dz(), NET);
        }

        void place(double[] p, double[] out) {
            double x = p[0] * scale;
            double y = p[1] * scale;
            double z = p[2] * scale;
            out[0] = ox - dz * x + dx * z;
            out[1] = oy + y;
            out[2] = oz + dx * x + dz * z;
        }

        double[] point(double x, double y, double z) {
            double[] out = new double[3];
            place(new double[] {x, y, z}, out);
            return out;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Seen from outside: the Movie's departure and arrival, where the server says they happened

    /** How long an outside departure or arrival is drawn, seconds. */
    static final double OUTSIDE_SECONDS = 2.4;

    /**
     * A departure seen from outside (the Movie's normal warp on a ship that is not yours): the bow snaps where she
     * was and its strings whip, a wake of strings shoots off down the lane, and a long trail of light runs out ahead of
     * her to a flash far off where she went.
     *
     * @param buffer a QUADS, position-colour buffer already begun, drawn additive
     * @param pose the world pose (camera rotation)
     * @param x where she was, camera-relative
     * @param y where she was, camera-relative
     * @param z where she was, camera-relative
     * @param radius her bubble's radius, metres
     * @param hx the lane's direction, x
     * @param hz the lane's direction, z
     * @param k seconds since she went
     * @param reducedMotion whether motion is reduced
     */
    static void departure(BufferBuilder buffer, Matrix4f pose, double x, double y, double z, double radius, double hx,
            double hz, double k, boolean reducedMotion) {
        Quads q = new Quads(buffer, pose, new int[1]);
        double la = Math.max(4, radius * 2);
        Basis o = new Basis(x, y, z, hx, hz, la * 0.9);
        bow(q, o, k, reducedMotion);
        Basis wake = new Basis(x + hx * la * 0.3, y, z + hz * la * 0.3, hx, hz, la);
        double[] a = new double[3];
        double[] b = new double[3];
        double[] pa = new double[3];
        double[] pb = new double[3];
        float[] warm = {1f, 0.8f, 0.55f};
        if (k < 1.2) {
            for (int s = 0; s < 24; s++) {
                double angle = Math.PI * 2 * s / 24;
                for (int j = 0; j < 16; j++) {
                    wakePoint(j / 16.0, angle, k, a);
                    wakePoint((j + 1) / 16.0, angle, k, b);
                    double g0 = Math.exp(-k * 3.2) * smooth(1, 0.1, j / 16.0);
                    double g1 = Math.exp(-k * 3.2) * smooth(1, 0.1, (j + 1) / 16.0);
                    string(q, wake, a, b, g0, g1, 0.0052, k, warm, warm, pa, pb);
                }
            }
        }
        double reach = Math.min(70, 900 / la);
        double e = Math.exp(-k * 4);
        float[] pale = {0.8f, 0.9f, 1f};
        double[] far = o.point(0, 0, reach / 0.9);
        q.ribbon(o.point(0, 0, Math.min(reach, k * 160) / 0.9), far, la * 0.22, TRAIL, e * 0.7, TRAIL, e * 0.9);
        q.ribbon(o.point(0, 0, 0), o.point(0, 0, Math.min(reach, 30) / 0.9), la * 0.06, pale, e * 0.5, pale, e * 0.7);
        q.spot(far, la * 11 * Math.exp(-k * 2.6) * smooth(0.05, 0.3, k), pale, 1);
    }

    /**
     * A spin-up seen from outside: the bow's strings gather round her and tighten towards the snap (the same bow,
     * at the same size, as the departure that follows), and her engines brighten over its last 1.4 s.
     *
     * @param buffer a QUADS, position-colour buffer already begun, drawn additive
     * @param pose the world pose
     * @param centre her middle, camera-relative
     * @param radius her bubble's radius, metres
     * @param hx her bow's level direction, x
     * @param hz her bow's level direction, z
     * @param k seconds to the snap, negative
     * @param reducedMotion whether motion is reduced
     */
    static void spinUp(BufferBuilder buffer, Matrix4f pose, double[] centre, double radius, double hx, double hz,
            double k, boolean reducedMotion) {
        Quads q = new Quads(buffer, pose, new int[1]);
        double la = Math.max(4, radius * 2);
        Basis o = new Basis(centre[0], centre[1], centre[2], hx, hz, la * 0.9);
        bow(q, o, k, reducedMotion);
        double engines = smooth(-1.4, 0, k);
        q.spot(o.point(0, 0, -0.5 / 0.9 * 0.8), la * 0.6 * engines, new float[] {1f, 0.62f, 0.3f}, engines * 0.8);
    }

    /** The wake's strings: thrown forward from where she was and flaring as they go (the Movie's net, mode 2). */
    static void wakePoint(double u, double angle, double k, double[] out) {
        double z = k * 58 - u * (6 + k * 40);
        double r = 0.05 + u * (0.5 + k * 7);
        out[0] = Math.cos(angle) * r;
        out[1] = Math.sin(angle) * r;
        out[2] = Math.min(z, 60);
    }

    /**
     * An arrival seen from outside: the net spread ahead of her catches her, bulges and springs back, and the trail
     * she came down fades behind her.
     *
     * @param buffer a QUADS, position-colour buffer already begun, drawn additive
     * @param pose the world pose
     * @param x where she arrived, camera-relative
     * @param y where she arrived, camera-relative
     * @param z where she arrived, camera-relative
     * @param radius her bubble's radius, metres
     * @param hx the lane's direction, x
     * @param hz the lane's direction, z
     * @param q seconds since she arrived
     * @param reducedMotion whether motion is reduced
     */
    static void arrival(BufferBuilder buffer, Matrix4f pose, double x, double y, double z, double radius, double hx,
            double hz, double q, boolean reducedMotion) {
        Quads quads = new Quads(buffer, pose, new int[1]);
        double la = Math.max(4, radius * 2);
        Basis o = new Basis(x + hx * radius * 0.2, y, z + hz * radius * 0.2, hx, hz, la);
        net(quads, o, q, reducedMotion, Math.min(60, 900 / la));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The bubble (the Movie's WALL shader, normal warp): an amber shell round her hull, clear where it faces you and
    // bright at its rim, sweeping on from her bow to her stern as it forms and swelling as it fades after the drop-out

    /** The bubble's amber (the Movie's {@code AMB}). */
    private static final float[] BUBBLE_AMBER = {1f, 0.55f, 0.18f};
    private static final int BUBBLE_RINGS = 28;
    private static final int BUBBLE_SEGMENTS = 56;

    /**
     * The Movie's bubble round one hull ({@code own(S)}): half her size on each axis, plus a margin a fifth of her
     * biggest measure ({@code big1}).
     *
     * @param sx her size across, metres
     * @param sy her height, metres
     * @param sz her length, metres
     * @return the bubble's radii across, up and along her
     */
    static double[] bubbleRadii(double sx, double sy, double sz) {
        double big = Math.max(sz, Math.max(sx * 1.3, sy * 1.7));
        return new double[] {sx * 0.5 + big * 0.2, sy * 0.5 + big * 0.22, sz * 0.5 + big * 0.24};
    }

    /**
     * Draws a bubble.
     *
     * @param buffer a QUADS, position-colour buffer already begun, drawn additive
     * @param pose the world pose (camera rotation)
     * @param centre her middle, camera-relative
     * @param axes her three axes (across, up, along to the bow), each as long as the bubble's radius on it
     * @param alpha how much of the bubble there is (the Movie's {@code al})
     * @param reveal how far it has swept from bow to stern, 0 to 1 (the Movie's {@code rv})
     * @param seconds the clock
     * @param aboard whether the viewer rides inside it: fainter, with a glow on its inside (the Movie's "Your ship")
     */
    static void bubble(BufferBuilder buffer, Matrix4f pose, double[] centre, double[][] axes, double alpha,
            double reveal, double seconds, boolean aboard) {
        if (alpha <= 0.01) {
            return;
        }
        Quads q = new Quads(buffer, pose, new int[1]);
        double al = alpha * (aboard ? 0.45 : 0.85);
        double inside = aboard ? 0.35 * alpha : 0;
        double front = 1.1 - 2.2 * reveal;
        double[][][] p = new double[BUBBLE_RINGS + 1][BUBBLE_SEGMENTS + 1][];
        float[][][] c = new float[BUBBLE_RINGS + 1][BUBBLE_SEGMENTS + 1][];
        double[] a2 = new double[3];
        double reach = 0;
        for (int i = 0; i < 3; i++) {
            a2[i] = axes[i][0] * axes[i][0] + axes[i][1] * axes[i][1] + axes[i][2] * axes[i][2];
            double u = -(centre[0] * axes[i][0] + centre[1] * axes[i][1] + centre[2] * axes[i][2]) / a2[i];
            reach += u * u;
        }
        // Seen from inside (the camera within her bubble: on her bridge, on her hull), the wall faces you
        // everywhere and its rim never shows: it is drawn as a veil of amber light flowing over you instead, with the
        // Movie's honeycomb net in it.
        boolean within = reach < 1;
        for (int i = 0; i <= BUBBLE_RINGS; i++) {
            // Rings along her length, so the sweep from the bow runs ring by ring.
            double polar = Math.PI * i / BUBBLE_RINGS;
            double dz = -Math.cos(polar);
            double ring = Math.sin(polar);
            for (int j = 0; j <= BUBBLE_SEGMENTS; j++) {
                double around = Math.PI * 2 * j / BUBBLE_SEGMENTS;
                double dx = Math.cos(around) * ring;
                double dy = Math.sin(around) * ring;
                double k = 1 + 0.012 * Math.sin(dy * 7 + seconds * 1.7) * Math.sin(dz * 5 - seconds * 2.3);
                double[] w = new double[3];
                double[] n = new double[3];
                for (int a = 0; a < 3; a++) {
                    w[a] = centre[a] + (axes[0][a] * dx + axes[1][a] * dy + axes[2][a] * dz) * k;
                    n[a] = axes[0][a] * dx / a2[0] + axes[1][a] * dy / a2[1] + axes[2][a] * dz / a2[2];
                }
                double nl = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
                double vl = Math.sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2]);
                double facing = nl < 1e-9 || vl < 1e-9 ? 1
                        : Math.abs((n[0] * w[0] + n[1] * w[1] + n[2] * w[2]) / (nl * vl));
                double f = 1 - facing;
                double flow = noise(dx * 6, dy * 6, dz * 3 + seconds * 1.6);
                double fine = noise(dx * 17, dy * 17, dz * 5 + seconds * 3.2);
                double f5 = Math.pow(f, 5);
                double e = al * (0.015 + 0.85 * f5 * (0.7 + 0.6 * flow) + 0.13 * f * f * flow
                        + 0.08 * Math.pow(fine, 4) * (1 + 2 * f));
                double rz = dz - front;
                double r = BUBBLE_AMBER[0] * e;
                double g = BUBBLE_AMBER[1] * e;
                double b = BUBBLE_AMBER[2] * e;
                if (reveal < 0.999 && rz >= 0) {
                    // The sweep's bright front.
                    double edge = Math.exp(-rz * 14) * al * 1.6;
                    r += (BUBBLE_AMBER[0] * 0.6 + 0.4) * edge;
                    g += (BUBBLE_AMBER[1] * 0.6 + 0.4) * edge;
                    b += (BUBBLE_AMBER[2] * 0.6 + 0.4) * edge;
                }
                double glow = inside * (0.04 + 0.10 * Math.pow(flow, 3) + 0.16 * Math.pow(fine, 6));
                if (within) {
                    double hx = around * 9 / Math.PI;
                    double hy = polar * 14 / Math.PI + (Math.floor(hx) % 2) * 0.5;
                    double cx = Math.abs(fract(hx) - 0.5);
                    double cy = Math.abs(fract(hy) - 0.5);
                    double cell = smooth(0.16, 0, Math.abs(Math.max(cx * 1.5 + cy, cy * 2) - 1));
                    glow += alpha * (0.07 + 0.28 * Math.pow(flow, 2) + 0.4 * Math.pow(fine, 5) + 0.22 * cell
                            * (0.5 + flow));
                }
                r += BUBBLE_AMBER[0] * glow;
                g += BUBBLE_AMBER[1] * glow;
                b += BUBBLE_AMBER[2] * glow;
                boolean shown = rz >= 0;
                p[i][j] = w;
                c[i][j] = shown ? new float[] {(float) (1 - Math.exp(-r * 1.15)), (float) (1 - Math.exp(-g * 1.15)),
                    (float) (1 - Math.exp(-b * 1.15))} : null;
            }
        }
        for (int i = 0; i < BUBBLE_RINGS; i++) {
            for (int j = 0; j < BUBBLE_SEGMENTS; j++) {
                float[] c0 = c[i][j];
                float[] c1 = c[i][j + 1];
                float[] c2 = c[i + 1][j + 1];
                float[] c3 = c[i + 1][j];
                if (c0 == null && c1 == null && c2 == null && c3 == null) {
                    continue;
                }
                corner(q, p[i][j], c0);
                corner(q, p[i][j + 1], c1);
                corner(q, p[i + 1][j + 1], c2);
                corner(q, p[i + 1][j], c3);
            }
        }
    }

    /** A bubble corner: its colour as light (additive), or dark where the sweep has not reached yet. */
    private static void corner(Quads q, double[] p, float[] rgb) {
        q.vertex(p, rgb == null ? BLACK : rgb, rgb == null ? 0 : 1);
    }

    private static final float[] BLACK = {0f, 0f, 0f};

    private static double[] world(Frame f, double x, double y, double z) {
        return new double[] {f.rx() * x + f.dx() * z, y, f.rz() * x + f.dz() * z};
    }

    /** A point on the shell round the camera, out along azimuth (sx, sy) at depth z (ahead over out). */
    private static void onShell(Frame f, double sx, double sy, double z, double[] out) {
        double l = Math.sqrt(1 + z * z);
        double x = sx / l * SHELL * 0.97;
        double y = sy / l * SHELL * 0.97;
        double zz = z / l * SHELL * 0.97;
        out[0] = f.rx() * x + f.dx() * zz;
        out[1] = y;
        out[2] = f.rz() * x + f.dz() * zz;
    }

    private static double time(Frame f) {
        return f.seconds() * (f.reducedMotion() ? 0.15 : 1);
    }

    static double smooth(double a, double b, double v) {
        double x = clamp((v - a) / (b - a));
        return x * x * (3 - 2 * x);
    }

    static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static float tone(double v) {
        return (float) (1 - Math.exp(-v * 1.25));
    }

    private static float[] mix(float[] a, float[] b, float k) {
        return new float[] {a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k};
    }

    private static double hash1(double n) {
        double x = Math.sin(n * 127.1) * 43758.5453;
        return x - Math.floor(x);
    }

    private static double fract(double v) {
        return v - Math.floor(v);
    }

    /** The Movie's {@code h3}: a hash of a lattice point. */
    private static double hash3(double x, double y, double z) {
        x = fract(x * 0.1031);
        y = fract(y * 0.1031);
        z = fract(z * 0.1031);
        double d = x * (y + 33.33) + y * (z + 33.33) + z * (x + 33.33);
        x += d;
        y += d;
        z += d;
        return fract((x + y) * z);
    }

    /** The Movie's {@code ns}: value noise, smooth between lattice points. */
    static double noise(double x, double y, double z) {
        double ix = Math.floor(x);
        double iy = Math.floor(y);
        double iz = Math.floor(z);
        double fx = x - ix;
        double fy = y - iy;
        double fz = z - iz;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        fz = fz * fz * (3 - 2 * fz);
        double a = lerp(hash3(ix, iy, iz), hash3(ix + 1, iy, iz), fx);
        double b = lerp(hash3(ix, iy + 1, iz), hash3(ix + 1, iy + 1, iz), fx);
        double c = lerp(hash3(ix, iy, iz + 1), hash3(ix + 1, iy, iz + 1), fx);
        double d = lerp(hash3(ix, iy + 1, iz + 1), hash3(ix + 1, iy + 1, iz + 1), fx);
        return lerp(lerp(a, b, fy), lerp(c, d, fy), fz);
    }

    private static double lerp(double a, double b, double k) {
        return a + (b - a) * k;
    }

    /** A QUADS buffer in the sky pass's pose. */
    private record Quads(BufferBuilder buffer, Matrix4f pose, int[] count) {

        static Quads begin(Tesselator tesselator, Matrix4f pose) {
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            return new Quads(buffer, pose, new int[1]);
        }

        void end(Tesselator tesselator) {
            if (count[0] == 0) {
                // Nothing was drawn: close the buffer without sending an empty draw. (discard() would leave it
                // building, and the next renderer to begin on the shared tesselator would crash.)
                close(buffer);
                return;
            }
            tesselator.end();
        }

        /** Closes a buffer still building, drawing nothing. */
        static void close(BufferBuilder buffer) {
            if (buffer.building()) {
                BufferBuilder.RenderedBuffer left = buffer.endOrDiscardIfEmpty();
                if (left != null) {
                    left.release();
                }
            }
        }

        void vertex(double[] p, float[] rgb, double alpha) {
            buffer.vertex(pose, (float) p[0], (float) p[1], (float) p[2])
                    .color(rgb[0], rgb[1], rgb[2], (float) Math.max(0, Math.min(1, alpha))).endVertex();
            count[0]++;
        }

        /** A strip from p0 to p1, turned to face the camera at the origin, its alpha running from a0 to a1. */
        void ribbon(double[] p0, double[] p1, double half, float[] c0, double a0, float[] c1, double a1) {
            if (a0 <= 0.003 && a1 <= 0.003) {
                return;
            }
            double sx = p1[0] - p0[0];
            double sy = p1[1] - p0[1];
            double sz = p1[2] - p0[2];
            double mx = (p0[0] + p1[0]) / 2;
            double my = (p0[1] + p1[1]) / 2;
            double mz = (p0[2] + p1[2]) / 2;
            double wx = sy * mz - sz * my;
            double wy = sz * mx - sx * mz;
            double wz = sx * my - sy * mx;
            double l = Math.sqrt(wx * wx + wy * wy + wz * wz);
            if (l < 1e-9) {
                return;
            }
            wx = wx / l * half;
            wy = wy / l * half;
            wz = wz / l * half;
            vertex(new double[] {p0[0] - wx, p0[1] - wy, p0[2] - wz}, c0, a0);
            vertex(new double[] {p0[0] + wx, p0[1] + wy, p0[2] + wz}, c0, a0);
            vertex(new double[] {p1[0] + wx, p1[1] + wy, p1[2] + wz}, c1, a1);
            vertex(new double[] {p1[0] - wx, p1[1] - wy, p1[2] - wz}, c1, a1);
        }

        /** A soft round light facing the camera at the origin, whichever way it lies. */
        void spot(double[] c, double radius, float[] rgb, double alpha) {
            double l = Math.sqrt(c[0] * c[0] + c[1] * c[1] + c[2] * c[2]);
            if (alpha <= 0 || radius <= 0 || l < 1e-6) {
                return;
            }
            double fx = c[0] / l;
            double fy = c[1] / l;
            double fz = c[2] / l;
            boolean steep = Math.abs(fy) > 0.9;
            double ux = steep ? 1 : 0;
            double uy = steep ? 0 : 1;
            double rx = -fz * uy;
            double ry = fz * ux;
            double rz = fx * uy - fy * ux;
            double rl = Math.sqrt(rx * rx + ry * ry + rz * rz);
            rx /= rl;
            ry /= rl;
            rz /= rl;
            double vx = ry * fz - rz * fy;
            double vy = rz * fx - rx * fz;
            double vz = rx * fy - ry * fx;
            int segments = 24;
            for (int s = 0; s < segments; s++) {
                double t0 = s * Math.PI * 2 / segments;
                double t1 = (s + 1) * Math.PI * 2 / segments;
                double[] e0 = {c[0] + (rx * Math.cos(t0) + vx * Math.sin(t0)) * radius,
                    c[1] + (ry * Math.cos(t0) + vy * Math.sin(t0)) * radius,
                    c[2] + (rz * Math.cos(t0) + vz * Math.sin(t0)) * radius};
                double[] e1 = {c[0] + (rx * Math.cos(t1) + vx * Math.sin(t1)) * radius,
                    c[1] + (ry * Math.cos(t1) + vy * Math.sin(t1)) * radius,
                    c[2] + (rz * Math.cos(t1) + vz * Math.sin(t1)) * radius};
                vertex(c, rgb, alpha);
                vertex(c, rgb, alpha);
                vertex(e1, rgb, 0);
                vertex(e0, rgb, 0);
            }
        }

        /** A soft disc facing the camera at the origin, bright in the middle and clear at its rim. */
        void disc(Frame f, double[] c, double radius, float[] rgb, double alpha) {
            if (alpha <= 0) {
                return;
            }
            int segments = 32;
            double[] e0 = new double[3];
            double[] e1 = new double[3];
            for (int s = 0; s < segments; s++) {
                double t0 = s * Math.PI * 2 / segments;
                double t1 = (s + 1) * Math.PI * 2 / segments;
                rim(f, c, t0, radius, e0);
                rim(f, c, t1, radius, e1);
                vertex(c, rgb, alpha);
                vertex(c, rgb, alpha);
                vertex(e1, rgb, 0);
                vertex(e0, rgb, 0);
            }
        }

        private static void rim(Frame f, double[] c, double angle, double radius, double[] out) {
            out[0] = c[0] + f.rx() * Math.cos(angle) * radius;
            out[1] = c[1] + Math.sin(angle) * radius;
            out[2] = c[2] + f.rz() * Math.cos(angle) * radius;
        }
    }
}
