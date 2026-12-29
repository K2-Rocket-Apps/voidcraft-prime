package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.warp.BreachFilm;
import dev.voidcraft.client.warp.BreachPlace;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Draws a ship breaking into another's warp ({@link WarpBreach}), as the Movie does: the bubble's wall pressed in,
 * cracked and torn open with the light of it and the sparks; the transwarp tunnel's wall gone to blocks with her own
 * tunnel behind the gap; the Riptide's stream reaching out for her and her colour soaking back along it. And, once she
 * is in, the one bubble, tunnel or stream that holds them all.
 */
final class WarpBreachLook {

    private static final float[] BLUE = {0.22f, 0.55f, 1f};
    private static final float[] AMBER = {1f, 0.55f, 0.18f};
    private static final float[] HOT = {1f, 0.5f, 0.14f};
    private static final float[] EMBER = {0.55f, 0.24f, 0.06f};
    private static final float[] TORN = {1f, 0.72f, 0.42f};
    private static final float[] TORN_FAR = {0.35f, 0.30f, 0.40f};
    private static final float[] BORED = {1f, 0.72f, 1f};
    private static final float[] BORED_FAR = {0.40f, 0.20f, 0.40f};
    private static final float[] SEAMS = {0.42f, 0.14f, 0.38f};
    private static final float[] WET = {0.34f, 0.25f, 0.17f};
    /** As many as the shaders can hold at once. */
    private static final int MOST = 5;
    private static final int SPARKS = 130;
    private static final int DROPS = 170;
    /** Where the stream that holds them ends, the other's lengths. */
    private static final double ASTERN = -8;
    private static final double AHEAD = 4.2;

    private static VertexBuffer tube;

    private WarpBreachLook() {
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The one who has not come yet

    /** Draws the other ship while this client has not been sent her: where the film has her. */
    static void picture(WorldRenderContext context, Vec3 camera, long now, boolean calm) {
        WarpBreach.StandIn other = WarpBreach.standIn();
        if (other == null || RenderPass.secondary()) {
            return;
        }
        // The first look at a new break-in is what sets whose axes it lies on, so those are read after it.
        Collection<WarpBreach.Film> films = WarpBreach.films(now);
        WarpHull own = WarpBreach.own();
        if (own == null) {
            return;
        }
        for (WarpBreach.Film f : films) {
            // Until a tunnel's wall is through there is nothing to be seen behind it.
            if (f.scene().way() == Warp.Kind.TRANSWARP && f.q(now) < -0.05 || f.much(now) < 0.5
                    || f.q(now) > 0 && other.engineHas(f.other())) {
                continue;
            }
            double[] at = f.chaser ? f.hostAt() : f.guestAt();
            other.draw(context, f.other(), at, new double[][] {own.right(), own.up(), own.bow()},
                    f.chaser ? 0 : WarpBreach.roll(f, now, calm), eye(f.holeAt(), camera), WarpBreach.glow(f, now));
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The bubble

    /**
     * The bubble that holds them, and what is thrown off as another breaks in.
     *
     * @param aboard whether it is seen from aboard one of them
     */
    static void draw(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, long now, double t, boolean aboard,
            boolean calm, boolean dim) {
        if (RenderPass.secondary()) {
            return;
        }
        WarpBreach.Together all = WarpBreach.together(now);
        if (all == null) {
            return;
        }
        if (WarpClient.visuals().way() == Warp.Kind.NORMAL) {
            bubble(pose, camera, all, now, t, aboard);
        }
        for (WarpBreach.Film f : WarpBreach.films(now)) {
            Warp.Kind way = f.scene().way();
            if (way != Warp.Kind.TRANSWARP) {
                hers(pose, camera, f, now, t, aboard);
            }
            switch (way) {
                case NORMAL -> torn(lights, camera, f, now, calm, dim);
                case TRANSWARP -> bored(lights, camera, f, now, dim);
                case RIPTIDE -> wash(lights, camera, f, now, calm);
            }
        }
    }

    private static void bubble(Matrix4f pose, Vec3 camera, WarpBreach.Together all, long now, double t,
            boolean aboard) {
        double swell = 1;
        for (WarpBreach.Film f : WarpBreach.films(now)) {
            double q = f.q(now);
            double k = f.chaser && q < 0 ? 1 : WarpMotion.ease(BreachFilm.FIRST, -4, q);
            swell = Math.max(swell, 1 + (BreachPlace.swell(f.scene()) - 1) * k
                    * (1 - WarpMotion.ease(0.4, 3.4, q)));
        }
        BreachPlace.Bubble b = BreachPlace.bubble(all.size(), swell, all.guests());
        double[] middle = WarpBreach.plus(all.at(), WarpBreach.off(b.middle()));
        WarpHull own = WarpBreach.own();
        double[][] axes = {scaled(own.right(), b.radii()[0]), scaled(own.up(), b.radii()[1]),
            scaled(own.bow(), b.radii()[2])};
        List<WarpBreach.Film> films = new ArrayList<>(WarpBreach.films(now));
        // Two bubbles that meet are told apart by their colour, and the one that is left keeps its own.
        double blue = films.isEmpty() ? 1 : 0;
        double there = films.isEmpty() ? 1 : 0;
        for (WarpBreach.Film f : films) {
            double come = WarpMotion.ease(BreachFilm.FIRST, BreachFilm.FIRST + 1.4, f.q(now)) * f.much(now);
            blue = Math.max(blue, f.chaser ? 1 : come);
            there = Math.max(there, f.chaser ? come : 1);
        }
        for (BreachPlace.Held g : all.guests()) {
            blue = films.isEmpty() ? Math.min(blue, g.much()) : blue;
        }
        float[] colour = mix(AMBER, BLUE, blue);
        double[] centre = eye(middle, camera);
        double alpha = (aboard ? 0.45 : 0.85) * there;
        double inside = (aboard ? 0.35 : 0) * there * within(centre, axes);
        if (films.isEmpty() && WarpStorm.wall(pose, centre, axes, t, alpha, inside, colour, now)) {
            return;
        }
        if (!wall(pose, centre, axes, t, alpha, inside, colour, films, all, b, now)) {
            WarpGpu.wall(pose, centre, axes, t, alpha, inside, 1, colour);
        }
    }

    private static boolean wall(Matrix4f pose, double[] centre, double[][] axes, double t, double alpha, double inside,
            float[] colour, List<WarpBreach.Film> films, WarpBreach.Together all, BreachPlace.Bubble b, long now) {
        ShaderInstance shader = WarpShaders.breach;
        if (shader == null) {
            return false;
        }
        try {
            WarpGpu.vector(shader, "Center", centre);
            WarpGpu.vector(shader, "AxisX", axes[0]);
            WarpGpu.vector(shader, "AxisY", axes[1]);
            WarpGpu.vector(shader, "AxisZ", axes[2]);
            shader.safeGetUniform("Time").set((float) (t % 1000));
            shader.safeGetUniform("Alpha").set((float) alpha);
            shader.safeGetUniform("Inside").set((float) inside);
            shader.safeGetUniform("Reveal").set(1f);
            shader.safeGetUniform("Col").set(colour[0], colour[1], colour[2]);
            shader.safeGetUniform("Hot").set(HOT[0], HOT[1], HOT[2]);
            int holes = 0;
            double cracks = 0.3;
            for (WarpBreach.Film f : films) {
                double q = f.q(now);
                if (holes == MOST || q > BreachFilm.HEALED) {
                    continue;
                }
                // Where she came through stays where it was while the bubble is stretched round her.
                double[] h = WarpBreach.on(WarpBreach.less(f.holeAt(), WarpBreach.plus(all.at(),
                        WarpBreach.off(b.middle()))));
                double[] d = {h[0] / b.radii()[0], h[1] / b.radii()[1], h[2] / b.radii()[2]};
                double l = Math.max(1e-6, Math.sqrt(WarpBreach.dot(d, d)));
                double much = f.much(now);
                double size = BreachPlace.size(f.scene());
                shader.safeGetUniform("At" + holes).set((float) (d[0] / l), (float) (d[1] / l), (float) (d[2] / l),
                        (float) (BreachFilm.open(q) * much));
                shader.safeGetUniform("Of" + holes).set((float) (BreachFilm.push(q) * much * Math.min(1, size)),
                        (float) (BreachFilm.ripple(q) * much), (float) size,
                        (float) (BreachFilm.crack(q) * (q > 0 ? 1 : much)));
                cracks = Math.max(cracks, Math.min(1, size * 1.78));
                holes++;
            }
            shader.safeGetUniform("Holes").set((float) holes);
            shader.safeGetUniform("CrackScale").set((float) cracks);
            WarpGpu.additive();
            WarpGpu.draw(WarpGpu.ball(), pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            WarpGpu.unclamp();
        }
    }

    /** Her own bubble: squeezed as she leans, and bursting; or by Riptide drawn out and gone as she melts in. */
    private static void hers(Matrix4f pose, Vec3 camera, WarpBreach.Film f, long now, double t, boolean aboard) {
        double q = f.q(now);
        boolean water = f.scene().way() == Warp.Kind.RIPTIDE;
        double left = water ? BreachFilm.Soak.ownLeft(q) : BreachFilm.ownLeft(q);
        if (f.chaser && q < 0) {
            // To those aboard her it was there all along; by Riptide it is only seen as she comes to the stream.
            left = water ? left : 1;
        }
        left *= f.much(now);
        if (left <= 0.004) {
            return;
        }
        double[] size = f.scene().guest();
        double[] r = WarpMotion.bubbleRadii(size[0], size[1], size[2]);
        double wide = water ? 1 : BreachFilm.ownSize(q) / BreachFilm.ownSqueeze(q);
        double along = water ? BreachFilm.Soak.ownLength(q) : BreachFilm.ownSize(q) * BreachFilm.ownSqueeze(q);
        WarpHull own = WarpBreach.own();
        boolean here = aboard && f.chaser;
        WarpGpu.wall(pose, eye(f.guestAt(), camera), new double[][] {scaled(own.right(), r[0] * wide),
            scaled(own.up(), r[1] * wide), scaled(own.bow(), r[2] * along)}, t, left * (here ? 0.45 : 0.85),
                here ? 0.35 * left : 0, 1, AMBER);
    }

    /** The light of the tear, and the sparks of the wall. */
    private static void torn(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now, boolean calm,
            boolean dim) {
        double q = f.q(now);
        double la = f.scene().guestLength();
        double[] at = eye(f.holeAt(), camera);
        double much = f.much(now);
        double push = BreachFilm.push(q) * much;
        lights.dot(at, la * (0.9 + 0.12 * WarpMotion.jolt(now / 1e9, 2)) * push, EMBER, 1);
        double flash = BreachFilm.flash(q) * (dim ? 0.25 : 1);
        if (flash > 0.004) {
            lights.dot(at, la * (2 + 7 * (1 - BreachFilm.flash(q))), TORN, flash * 1.1);
            lights.dot(at, la * 10, TORN_FAR, flash);
        }
        if (q <= 0 || q >= 3.2 || calm) {
            return;
        }
        double[] n = WarpBreach.off(BreachPlace.out(f.scene()));
        double[][] across = across(n);
        double x = 1 - Math.exp(-q * 1.7);
        for (int i = 0; i < SPARKS; i++) {
            double life = 1 - q / (1.1 + 2 * chance(i, 3));
            if (life <= 0) {
                continue;
            }
            double turn = chance(i, 0) * 6.283;
            double out = la * (0.25 + (0.25 + chance(i, 1) * 1.3) * x * 1.9);
            double off = la * (chance(i, 2) * 1.3 - 0.75) * x * 1.8;
            // Swept back past her by the lane as they cool.
            double back = -la * 0.5 * q * q * chance(i, 5);
            double[] bow = WarpBreach.own().bow();
            double[] p = new double[3];
            for (int a = 0; a < 3; a++) {
                p[a] = at[a] + across[0][a] * Math.cos(turn) * out + across[1][a] * Math.sin(turn) * out + n[a] * off
                        + bow[a] * back;
            }
            float cool = (float) (chance(i, 2) * chance(i, 2) * 0.8);
            lights.dot(p, (0.7 + chance(i, 4) * 1.6) * la * 0.045 * (0.4 + life), new float[] {1 - 0.3f * cool,
                0.42f + 0.43f * cool, 0.12f + 0.88f * cool}, life * 1.1);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The tunnel

    private static void bored(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now, boolean dim) {
        double q = f.q(now);
        if (f.chaser && q < 0) {
            return;
        }
        double wide = gap(f);
        double[] n = WarpBreach.off(BreachPlace.out(f.scene()));
        double[] at = eye(f.holeAt(), camera);
        double push = BreachFilm.Bore.push(q) * f.much(now);
        lights.dot(plus(at, n, -4), wide * (1.5 + 0.2 * WarpMotion.jolt(now / 1e9, 2)) * push, SEAMS, 1);
        double flash = BreachFilm.Bore.flash(q) * (dim ? 0.25 : 1);
        if (flash > 0.004) {
            lights.dot(plus(at, n, -wide * 0.3), wide * (2.2 + 3 * (1 - BreachFilm.Bore.flash(q))), BORED, flash);
            lights.dot(at, wide * 7, BORED_FAR, flash);
        }
    }

    /** How wide the gap in the tunnel's wall is, metres. */
    private static double gap(WarpBreach.Film f) {
        return Math.min(f.scene().guestLength() * 0.95, f.scene().round() * 0.8);
    }

    /** The blocks of the tunnel's wall, thrown in ahead of her; solid, so before any light. */
    static void blocks(Matrix4f pose, Vec3 camera, long now, boolean calm) {
        if (calm || RenderPass.secondary()) {
            return;
        }
        for (WarpBreach.Film f : WarpBreach.films(now)) {
            double q = f.q(now);
            if (f.scene().way() != Warp.Kind.TRANSWARP || q <= 0 || q >= 3.2) {
                continue;
            }
            double[] in = scaled(WarpBreach.off(BreachPlace.out(f.scene())), -1);
            double[][] across = across(in);
            WarpGpu.blocks(pose, eye(f.holeAt(), camera), across[0], across[1], in, gap(f) / 1.05,
                    new TranswarpMotion.Run(TranswarpMotion.Blocks.BLOWN_OUT, q, 3.2, 0.55), 1.05);
        }
    }

    /**
     * The tunnel while another bores into it, and with those who did in it.
     *
     * @param h her own hull as she is drawn
     * @param p how she moves in it
     * @param f the tunnel as it is round her and her group
     * @param outside whether it is the Warp camera's
     * @param end how bright the light at its end is
     * @return whether it was drawn; false when the tunnel is only her own
     */
    static boolean tunnel(Matrix4f pose, WarpHull h, TranswarpMotion.Pose p, WarpShots.Flock f, Vec3 camera,
            boolean outside, double t, double end, double space, long now) {
        WarpBreach.Together all = RenderPass.secondary() ? null : WarpBreach.together(now);
        if (all == null) {
            return false;
        }
        WarpBreach.Film near = WarpBreach.nearest(now);
        double q = near == null ? BreachFilm.LAST : near.q(now);
        if (near != null && near.chaser && q < 0) {
            // Still in her own: the wall she drives at is the light at the end of it.
            double light = near.much(now) * (0.35 * WarpMotion.ease(BreachFilm.FIRST, -3, q)
                    + 0.65 * BreachFilm.Bore.push(q));
            double[] eye = outside ? null : new double[] {(p.right() * h.length() - f.centre()[0]) / f.tunnel(),
                (p.up() * h.length() - f.centre()[1]) / f.tunnel(), p.along() * h.length() / f.tunnel()};
            return WarpGpu.tunnel(pose, h.right(), h.up(), h.bow(),
                    outside ? TranswarpSky.inTunnel(h, camera, f) : eye, t, Math.max(end, light), space);
        }
        Round r = round(all, f, near, now);
        double[] from = outside ? new double[] {camera.x, camera.y, camera.z}
                : WarpBreach.plus(h.centre(), WarpBreach.off(scaled(new double[] {p.right(), p.up(), p.along()},
                        h.length())));
        double[] eye = WarpBreach.on(scaled(WarpBreach.less(from, r.middle()), 1 / r.wide()));
        double off = Math.hypot(eye[0], eye[1]);
        if (off > 0.86) {
            eye[0] *= 0.86 / off;
            eye[1] *= 0.86 / off;
        }
        double[][] axes = outside ? new double[][] {h.right(), h.up(), h.bow()}
                : WarpBreach.lean(new double[][] {h.right(), h.up(), h.bow()}, now);
        if (near == null) {
            // Whole again: it is the tunnel of any warp, turbulence and all, only wide enough for them.
            return WarpStorm.tunnel(pose, axes, eye, t, end, space, now)
                    || WarpGpu.tunnel(pose, axes[0], axes[1], axes[2], eye, t, end, space);
        }
        return bored(pose, axes, eye, from, near, r, t, end, space, now);
    }

    private static boolean bored(Matrix4f pose, double[][] axes, double[] eye, double[] from, WarpBreach.Film f,
            Round r, double t, double end, double alpha, long now) {
        ShaderInstance shader = WarpShaders.bored;
        if (shader == null) {
            return false;
        }
        try {
            WarpGpu.vector(shader, "Right", axes[0]);
            WarpGpu.vector(shader, "Up", axes[1]);
            WarpGpu.vector(shader, "Ahead", axes[2]);
            WarpGpu.vector(shader, "Eye", eye);
            shader.safeGetUniform("Winding").set((float) Math.sin(t * 0.37), (float) (Math.cos(t * 0.29) * 0.7));
            shader.safeGetUniform("Time").set((float) (t % 1000));
            shader.safeGetUniform("End").set((float) end);
            shader.safeGetUniform("Alpha").set((float) Math.min(1, alpha));
            double q = f.q(now);
            boolean seen = q < BreachFilm.LAST - 1.5;
            double much = f.much(now);
            double[] d = BreachPlace.out(f.scene());
            double along = WarpBreach.on(WarpBreach.less(f.holeAt(), from))[2] / r.wide() + eye[2];
            double wide = gap(f) / r.wide();
            shader.safeGetUniform("Bore").set((float) d[0], (float) d[1], (float) along, (float) wide);
            double[] away = scaled(BreachPlace.in(f.scene()), -1);
            WarpGpu.vector(shader, "BoreFrom", away);
            shader.safeGetUniform("Open").set((float) (seen ? BreachFilm.Bore.open(q) * much : 0));
            shader.safeGetUniform("Seams").set((float) (seen ? BreachFilm.Bore.seams(q) * much : 0));
            shader.safeGetUniform("Square").set((float) (seen ? BreachFilm.Bore.square(q) : 0));
            WarpGpu.declareBlend();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            WarpGpu.draw(WarpGpu.ball(), new Matrix4f(pose).scale(90), shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        }
    }

    /** A tunnel or a stream: a point on its middle, world, and its radius, metres. */
    private record Round(double[] middle, double wide) {
    }

    /** The one round them all: as it was round the other, widened to take each of them in once she is through. */
    private static Round round(WarpBreach.Together all, WarpShots.Flock f, WarpBreach.Film near, long now) {
        double lh = WarpMotion.shipLength(all.size()[0], all.size()[1], all.size()[2]);
        boolean tunnel = WarpClient.visuals().way() == Warp.Kind.TRANSWARP;
        boolean guest = near != null ? near.chaser : WarpMates.broken().stream().anyMatch(WarpBreach::mine);
        double wide = tunnel ? Math.max(lh * TranswarpMotion.TUNNEL_RADIUS, guest ? 0 : f.tunnel()) : lh * 0.8;
        double[] c = guest || !tunnel ? new double[3] : f.centre().clone();
        c[2] = 0;
        if (near != null) {
            // About the other while it is torn and she is beside her; then about all of them as they keep.
            double come = (near.chaser ? 1 : WarpMotion.ease(BreachFilm.FIRST, -3, near.q(now)))
                    * (1 - WarpMotion.ease(BreachFilm.HEALED + 1, BreachFilm.LAST, near.q(now)));
            c[0] *= 1 - come;
            c[1] *= 1 - come;
            wide += Math.max(0, near.scene().round() - wide) * come;
        }
        for (int i = 0; i < all.guests().size(); i++) {
            BreachPlace.Held g = all.guests().get(i);
            double r = WarpMotion.shipLength(g.size()[0], g.size()[1], g.size()[2]) * 0.75;
            long id = all.ids().get(i);
            double sliding = 1;
            for (WarpBreach.Film film : WarpBreach.films(now)) {
                if (film.guest == id) {
                    // Until she slides out to her place, she is where it is wide enough already.
                    sliding = WarpMotion.ease(BreachFilm.HEALED, BreachFilm.HEALED + 1, film.q(now));
                }
            }
            if (sliding <= 0) {
                continue;
            }
            double dx = g.middle()[0] - c[0];
            double dy = g.middle()[1] - c[1];
            double d = Math.hypot(dx, dy);
            double grow = Math.max(0, (d + r - wide) / 2) * sliding;
            if (grow > 0 && d > 1e-6) {
                c[0] += dx / d * grow;
                c[1] += dy / d * grow;
                wide += grow;
            }
        }
        return new Round(WarpBreach.plus(all.at(), WarpBreach.off(c)), wide);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The stream

    /**
     * The stream that holds them all.
     *
     * @param camera the camera
     * @param alpha how much of it there is
     * @return how much of her own stream is still to be drawn: 1 when there is none that holds others
     */
    static double stream(Matrix4f pose, Vec3 camera, double t, double alpha, long now) {
        WarpBreach.Together all = RenderPass.secondary() ? null : WarpBreach.together(now);
        ShaderInstance shader = WarpShaders.soak;
        if (all == null || shader == null || alpha <= 0.002) {
            return 1;
        }
        WarpBreach.Film near = WarpBreach.nearest(now);
        double come = near == null || WarpMates.guests() ? 1
                : WarpMotion.ease(BreachFilm.FIRST, BreachFilm.FIRST + 1.2, near.q(now)) * near.much(now);
        Round r = round(all, null, near, now);
        double lh = WarpMotion.shipLength(all.size()[0], all.size()[1], all.size()[2]);
        WarpHull own = WarpBreach.own();
        double[] at = eye(r.middle(), camera);
        double[] on = WarpBreach.on(at);
        try {
            WarpGpu.vector(shader, "At", at);
            WarpGpu.vector(shader, "Bx", own.right());
            WarpGpu.vector(shader, "By", own.up());
            WarpGpu.vector(shader, "Bz", own.bow());
            shader.safeGetUniform("Reach").set((float) (ASTERN * lh), (float) (AHEAD * lh));
            shader.safeGetUniform("Ends").set((float) ASTERN, (float) AHEAD);
            shader.safeGetUniform("Wide").set((float) r.wide());
            shader.safeGetUniform("Guest").set((float) lh);
            shader.safeGetUniform("Unit").set((float) (48 / lh));
            shader.safeGetUniform("Time").set((float) (t % 1000));
            shader.safeGetUniform("Alpha").set((float) (alpha * come));
            shader.safeGetUniform("Inside").set((float) WarpMotion.ease(1.15, 0.9, Math.hypot(on[0], on[1])
                    / r.wide()));
            shader.safeGetUniform("Cold").set(0.12f, 0.42f, 1f);
            shader.safeGetUniform("Bright").set(0.62f, 0.9f, 1f);
            for (int i = 0; i < MOST; i++) {
                double[] d = {1, 0};
                double pull = 0;
                double ring = 0;
                double soaked = 0;
                if (i < all.guests().size()) {
                    double[] g = all.guests().get(i).middle();
                    double l = Math.max(1e-6, Math.hypot(g[0], g[1]));
                    d = new double[] {g[0] / l, g[1] / l};
                    soaked = 0.95;
                    for (WarpBreach.Film f : WarpBreach.films(now)) {
                        if (f.guest == all.ids().get(i)) {
                            double q = f.q(now);
                            double[] from = BreachPlace.out(f.scene());
                            d = new double[] {from[0], from[1]};
                            pull = BreachFilm.Soak.reach(q) * f.much(now)
                                    * Math.min(1.6, f.scene().guestLength() / lh);
                            ring = BreachFilm.Soak.melt(q) * (1 - WarpMotion.ease(4, 6.5, q));
                            soaked = BreachFilm.Soak.colour(q);
                        }
                    }
                }
                shader.safeGetUniform("Meet" + i).set((float) d[0], (float) d[1], 0f);
                shader.safeGetUniform("Pull" + i).set((float) pull, (float) ring);
                shader.safeGetUniform("Soak" + i).set((float) d[0], (float) d[1], 0f, (float) soaked);
            }
            WarpGpu.additive();
            tube = tube == null ? WarpGpu.grid(160, 56) : tube;
            WarpGpu.draw(tube, pose, shader);
            return 1 - come;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return 1;
        } finally {
            WarpGpu.unclamp();
        }
    }

    /** What she throws up as she goes through the stream's skin. */
    private static void wash(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now, boolean calm) {
        double q = f.q(now);
        double la = f.scene().guestLength();
        double[] at = eye(f.holeAt(), camera);
        double reach = BreachFilm.Soak.reach(q) * f.much(now);
        lights.dot(at, la * reach, WET, reach);
        double wash = BreachFilm.Soak.wash(q);
        if (wash <= 0 || wash >= 2.4 || calm) {
            return;
        }
        double[] n = WarpBreach.off(BreachPlace.out(f.scene()));
        double[][] across = across(n);
        double x = 1 - Math.exp(-wash * 1.8);
        for (int i = 0; i < DROPS; i++) {
            double life = 1 - wash / (1 + 1.4 * chance(i, 3));
            if (life <= 0) {
                continue;
            }
            double turn = chance(i, 0) * 6.283;
            double up = la * (chance(i, 1) * 1.1 * x - 0.42 * wash * wash * chance(i, 4));
            double out = la * (0.22 + (0.2 + chance(i, 2) * 0.7) * x);
            double[] p = new double[3];
            for (int a = 0; a < 3; a++) {
                p[a] = at[a] + across[0][a] * Math.cos(turn) * out + across[1][a] * Math.sin(turn) * out + n[a] * up;
            }
            lights.dot(p, la * 0.035 * (0.5 + chance(i, 4)), new float[] {0.55f, 0.75f, 1f}, life);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** How far the eye is inside a bubble: 1 inside, 0 outside, between them at its wall. */
    private static double within(double[] centre, double[][] axes) {
        double sum = 0;
        for (int a = 0; a < 3; a++) {
            double d = WarpBreach.dot(centre, axes[a]) / WarpBreach.dot(axes[a], axes[a]);
            sum += d * d;
        }
        return WarpMotion.ease(1.1, 0.92, Math.sqrt(sum));
    }

    private static double[] eye(double[] world, Vec3 camera) {
        return new double[] {world[0] - camera.x, world[1] - camera.y, world[2] - camera.z};
    }

    /** Two ways across one, unit. */
    private static double[][] across(double[] n) {
        double[] u = Math.abs(n[1]) > 0.9 ? new double[] {1, 0, 0} : new double[] {0, 1, 0};
        double[] x = cross(u, n);
        double l = Math.sqrt(WarpBreach.dot(x, x));
        x = scaled(x, 1 / l);
        return new double[][] {x, cross(n, x)};
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double chance(int i, int k) {
        double x = Math.sin(i * 91.7 + (k + 1) * 37.3) * 43758.5453;
        return x - Math.floor(x);
    }

    private static float[] mix(float[] a, float[] b, double k) {
        float[] out = new float[3];
        for (int i = 0; i < 3; i++) {
            out[i] = (float) (a[i] + (b[i] - a[i]) * k);
        }
        return out;
    }

    private static double[] plus(double[] p, double[] v, double by) {
        return new double[] {p[0] + v[0] * by, p[1] + v[1] * by, p[2] + v[2] * by};
    }

    private static double[] scaled(double[] v, double k) {
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }
}
