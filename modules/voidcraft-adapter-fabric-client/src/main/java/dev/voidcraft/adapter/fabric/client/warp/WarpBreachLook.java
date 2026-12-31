package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.farhull.FarHullClient;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.warp.BreachFilm;
import dev.voidcraft.client.warp.ChaseAway;
import dev.voidcraft.client.warp.ChaseRoad;
import dev.voidcraft.client.warp.ChaseWall;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Draws ships running another down in warp and breaking in ({@link WarpBreach}), as the Movie does ({@code movie.js}:
 * {@code paintInv}, {@code paintJoin}). By the ordinary warp each comes in her own bubble, leans on the wall, and tears
 * it open with the light of it and the sparks. By Transwarp a second tunnel swings in behind the first and bores into
 * it, seen from outside both, and the wall goes to blocks. By Riptide they come alongside like comets, the stream
 * reaches out, and their colour soaks back along it. And, once they are in, the one bubble, tunnel or stream round all.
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
    private static final float[] MAGENTA = {1f, 0.28f, 0.85f};
    private static final float[] SOAKED = {1f, 0.55f, 0.2f};
    private static final float[] STAR = {0.9f, 0.5f, 0.2f};
    /** The two tunnels as they are seen from outside, and the head of the one that bores. */
    private static final float[][] PIPE = {{0.95f, 0.16f, 0.72f}, {0.62f, 0.5f, 1f}};
    private static final float[][] HERS = {{1f, 0.30f, 0.45f}, {1f, 0.72f, 0.9f}};
    private static final float[] HEAD = {1f, 0.55f, 0.85f};
    private static final float[] BITE = {0.9f, 0.4f, 0.8f};
    /** She gets away: her trail, the spark she goes out as, the strings she snaps, the end of her tunnel. */
    private static final float[] FLED = {0.55f, 0.8f, 1f};
    private static final float[] SPARK_BLUE = {0.75f, 0.9f, 1f};
    private static final float[] SPARK_PINK = {1f, 0.7f, 0.95f};
    private static final float[] END_PINK = {1f, 0.6f, 0.95f};
    private static final float[] STRING_BLUE = {0.5f, 0.78f, 1f};
    private static final float[] STRING_AMBER = {1f, 0.55f, 0.2f};
    private static final double[][] STREAKS = {{0, 0}, {1, 0.3}, {-1, 0.3}, {0.5, -0.4}, {-0.5, -0.4}};
    private static final int RING = 48;
    private static final float[] WET = {0.34f, 0.25f, 0.17f};
    /** As many as the shaders can hold at once. */
    private static final int MOST = 5;
    private static final int SPARKS = 130;
    private static final int DROPS = 170;
    /** Where the stream that holds them ends, the other's lengths. */
    private static final double ASTERN = -8;
    private static final double AHEAD = 4.2;

    private static VertexBuffer grid;

    private WarpBreachLook() {
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The one who has not come yet

    /** Draws every ship of a chase this client has not been sent, where the film has her. */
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
        boolean hostDone = false;
        for (WarpBreach.Film f : films) {
            if (f.away() && f.much(now) < 0.5) {
                continue;
            }
            // Made ready behind the wall already, or she would be there only when it is torn.
            long whom = f.chaser() ? f.host : f.guest;
            FarHullClient.breachBlocks(whom).ifPresent(sent ->
                    WarpHullModel.prepareGuest(Minecraft.getInstance().level, sent));
            if (!f.chaser() && !hidden(f, now, 0.2) && !other.engineHas(f.guest)) {
                stand(context, other, f.guest, f.guestAt(), f.pose(), camera, f, now);
            }
            if (f.chaser() && !hostDone && !f.gone(now) && !hidden(f, now, -0.05) && !other.engineHas(f.host)) {
                stand(context, other, f.host, f.hostAt(), null, camera, f, now);
                hostDone = true;
            }
        }
    }

    /** Whether a tunnel's wall is still between the viewer and the other: there is nothing to be seen behind it. */
    private static boolean hidden(WarpBreach.Film f, long now, double through) {
        return f.way() == Warp.Kind.TRANSWARP && f.q(now) < through && !WarpBreach.outside(now);
    }

    private static void stand(WorldRenderContext context, WarpBreach.StandIn other, long id, double[] at,
            ChaseRoad.Pose pose, Vec3 camera, WarpBreach.Film f, long now) {
        WarpHull own = WarpBreach.own();
        double[][] axes = {own.right(), own.up(), own.bow()};
        if (pose != null) {
            axes = new double[][] {WarpBreach.off(pose.axes()[0]), WarpBreach.off(pose.axes()[1]),
                scaled(WarpBreach.off(pose.axes()[2]), pose.stretch())};
        }
        // One far astern may be past the end of the view: nearer and smaller by as much she looks the same.
        double[] c = eye(at, camera);
        double[] size = pose == null ? f.stage().host() : f.guestSize();
        double k = near(c, WarpMotion.shipLength(size[0], size[1], size[2]));
        double[] lamp = scaled(eye(f.holeAt(), camera), k);
        if (f.dropped()) {
            // She dwindles into the dark astern: nothing fades a hull.
            double left = WarpMotion.ease(0, 0.6, f.much(now));
            axes = new double[][] {scaled(axes[0], left), scaled(axes[1], left), scaled(axes[2], left)};
        }
        double[] centre = {camera.x + c[0] * k, camera.y + c[1] * k, camera.z + c[2] * k};
        double[][] drawn = {scaled(axes[0], k), scaled(axes[1], k), scaled(axes[2], k)};
        // Her own blocks once they are here, in the light everybody in the lane has; until then her outer shape.
        if (!WarpLight.guest(context, id, centre, drawn, size, laneLight(f, at, axes, size, now))) {
            other.draw(context, id, centre, drawn, 0, lamp, WarpBreach.glow(f, now));
        }
    }

    /** @return the light on a ship in that lane, as the painter of each has it, with the break's in it */
    private static WarpLight.HullLight laneLight(WarpBreach.Film f, double[] at, double[][] axes, double[] size,
            long now) {
        boolean tunnel = f.way() == Warp.Kind.TRANSWARP;
        WarpHull h = WarpGuest.hull(at, new double[][] {unit(axes[0]), unit(axes[1]), unit(axes[2])}, size);
        return WarpBreach.lit(new WarpLight.HullLight(1, tunnel ? TranswarpOutside.KEY_TUNNEL : WarpLight.KEY_WARP,
                tunnel ? TranswarpOutside.SIDE_TUNNEL : WarpLight.SIDE_WARP,
                tunnel ? TranswarpOutside.RIM : WarpLight.RIM, new double[] {0, h.length() * 0.5, h.length() * 12},
                new float[] {0, 0, 0}), h, now);
    }

    private static double[] unit(double[] v) {
        return scaled(v, 1 / Math.max(1e-9, Math.sqrt(WarpBreach.dot(v, v))));
    }

    /** @return how much nearer something is drawn so that all of it is inside the view, 1 when it is */
    private static double near(double[] at, double size) {
        double far = Math.sqrt(WarpBreach.dot(at, at)) + size;
        return Math.min(1, 0.85 * RenderSystem.getProjectionMatrix().perspectiveFar() / Math.max(1, far));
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
        WarpBreach.Film lead = WarpBreach.lead(now);
        if (lead != null && lead.way() == Warp.Kind.TRANSWARP) {
            if (WarpBreach.outside(now)) {
                tunnels(pose, lights, camera, lead, all, now, t);
            } else {
                bored(lights, camera, lead, now, dim);
            }
        }
        for (WarpBreach.Film f : WarpBreach.films(now)) {
            switch (f.way()) {
                case NORMAL -> {
                    hers(pose, camera, f, now, t, aboard);
                    torn(lights, camera, f, now, calm, dim);
                }
                case RIPTIDE -> {
                    comet(pose, lights, camera, f, now, t);
                    soaking(lights, camera, f, all, now);
                    wash(lights, camera, f, now, calm);
                }
                default -> through(lights, camera, f, now);
            }
            burning(lights, camera, f, now);
        }
        if (lead != null && lead.away() && lead.chaser() && (lead.way() != Warp.Kind.TRANSWARP
                || WarpBreach.outside(now))) {
            fled(pose, lights, camera, lead, now, dim);
        }
    }

    /**
     * She gets away ({@code movie.js}: {@code paintAway}): the light she leaves behind as she draws off, the strings of
     * her bubble or the end of her tunnel or the drops of her stream, and the spark she goes out as.
     */
    private static void fled(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now,
            boolean dim) {
        double q = f.fled(now);
        double x = ChaseAway.off(q);
        double l = f.stage().length();
        double[] r = f.stage().radii();
        WarpHull own = WarpBreach.own();
        float[] colour = f.way() == Warp.Kind.TRANSWARP ? MAGENTA : FLED;
        if (!f.gone(now) && x > 0.2) {
            double run = Math.min(ChaseAway.ahead(q) * l * 0.8, l * 9);
            double k = near(eye(f.hostAt(), camera), run);
            for (double[] s : STREAKS) {
                double[] head = eye(WarpBreach.plus(f.hostAt(), WarpBreach.off(new double[] {s[0] * r[0] * 0.5,
                    s[1] * r[1], 0})), camera);
                lights.strip(scaled(plus(head, own.bow(), -run), k), scaled(head, k), l * 0.05 * (1 + x) * k, colour, 0,
                        0.6 * WarpMotion.ease(0.2, 1, x));
            }
        }
        double spark = ChaseAway.spark(q);
        if (spark > 0.004) {
            double[] at = plus(eye(f.base(), camera), own.bow(), ChaseAway.ahead(ChaseAway.GONE) * l);
            double k = near(at, l * 10);
            at = scaled(at, k);
            lights.dot(at, l * 9 * k * spark, f.way() == Warp.Kind.TRANSWARP ? SPARK_PINK : SPARK_BLUE,
                    dim ? 0.35 : 1);
            double after = q - ChaseAway.GONE;
            if (after > 0 && after < 1.6) {
                ring(lights, at, l * (1.5 + 9 * after) * k, l * 0.35 * k, colour, Math.exp(-after * 2.6));
            }
        }
        double[] base = eye(f.base(), camera);
        switch (f.way()) {
            case NORMAL -> {
                if (x > 0 && x < 2.4) {
                    WarpGpu.strings(pose, plus(base, own.bow(), r[2] * 0.9), own.right(), own.up(), own.bow(),
                            Math.max(r[0], r[1]) * 1.1, x - 0.5, WarpGpu.BOW, ChaseAway.taut(q), 0,
                            0.8 * (1 - WarpMotion.ease(1.5, 2.4, x)), 1, STRING_BLUE, STRING_AMBER);
                }
            }
            case TRANSWARP -> {
                double fall = x - 1.05;
                if (fall > 0) {
                    lights.dot(plus(base, own.bow(), l * 2.4), f.stage().round() * 3 * Math.exp(-fall * 2.4), END_PINK,
                            dim ? 0.35 : 1);
                }
            }
            case RIPTIDE -> {
                double wide = f.stage().round();
                for (double[] s : new double[][] {{-0.1, 0}, {0.5, 0.25}}) {
                    double[] at = plus(plus(base, own.up(), wide * (s[0] - 0.2)), own.bow(), l * (0.6 + s[0] * 3));
                    drops(lights, at, own.bow(), wide * 0.75, x - 0.8 - s[1]);
                }
            }
        }
    }

    /** A ring of light round a place, turned to the camera. */
    private static void ring(WarpGpu.Lights lights, double[] at, double round, double thick, float[] colour,
            double alpha) {
        double far = Math.sqrt(WarpBreach.dot(at, at));
        if (far < 1e-6 || alpha <= 0.004) {
            return;
        }
        double[][] across = across(scaled(at, 1 / far));
        double[] before = plus(at, across[0], round);
        for (int i = 1; i <= RING; i++) {
            double a = i * 2 * Math.PI / RING;
            double[] next = plus(plus(at, across[0], Math.cos(a) * round), across[1], Math.sin(a) * round);
            lights.strip(before, next, thick, colour, alpha * 0.6, alpha * 0.6);
            before = next;
        }
    }

    /** Her engines while the engine does not draw her, and the star she is from far off. */
    private static void burning(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now) {
        WarpBreach.StandIn other = WarpBreach.standIn();
        if (f.chaser() || other == null || other.engineHas(f.guest) || hidden(f, now, 0.2)) {
            return;
        }
        double much = f.much(now);
        double[] size = f.guestSize();
        double[][] a = f.pose().axes();
        double glow = f.pose().glow();
        double[] hot = f.way() == Warp.Kind.TRANSWARP ? new double[] {1, 0.42, 0.7} : new double[] {1, 0.5, 0.16};
        for (int side = -1; side <= 1; side += 2) {
            double[] p = plus(plus(f.pose().at(), a[2], -size[2] * 0.5 * f.pose().stretch()), a[0],
                    side * size[0] * 0.33);
            lights.dot(eye(WarpBreach.plus(f.hostAt(), WarpBreach.off(p)), camera),
                    Math.max(size[0] * 0.6, size[2] * 0.36) * (0.8 + 0.25 * glow) * 0.5,
                    new float[] {(float) hot[0], (float) hot[1], (float) hot[2]}, (0.75 + 0.25 * glow) * much);
        }
        double[] at = eye(f.guestAt(), camera);
        double far = Math.sqrt(WarpBreach.dot(at, at));
        double star = WarpMotion.ease(2.4, 3.4, far / f.stage().length());
        if (f.way() != Warp.Kind.TRANSWARP) {
            lights.dot(at, far * (f.order() > 0 ? 0.016 : 0.025), STAR, star * much);
        }
    }

    private static void bubble(Matrix4f pose, Vec3 camera, WarpBreach.Together all, long now, double t,
            boolean aboard) {
        WarpHull own = WarpBreach.own();
        double[] r = all.radii().clone();
        List<WarpBreach.Film> films = new ArrayList<>(WarpBreach.films(now));
        boolean out = false;
        for (WarpBreach.Film f : films) {
            if (f.chaser() && f.away()) {
                r[2] *= ChaseAway.stretch(f.fled(now));
                out = f.gone(now);
            }
        }
        if (out) {
            return;
        }
        double[][] axes = {scaled(own.right(), r[0]), scaled(own.up(), r[1]), scaled(own.bow(), r[2])};
        // Two bubbles that meet are told apart by their colour, and the one that is left keeps its own.
        double blue = films.isEmpty() ? 1 : 0;
        double there = films.isEmpty() ? 1 : 0;
        for (WarpBreach.Film f : films) {
            double come = WarpMotion.ease(BreachFilm.FIRST, BreachFilm.FIRST + 1.4, f.q(now)) * f.much(now);
            blue = Math.max(blue, f.chaser() ? 1 : come);
            there = Math.max(there, f.chaser() ? come : 1);
        }
        for (ChaseWall.Held g : all.guests()) {
            blue = films.isEmpty() ? Math.min(blue, g.much()) : blue;
        }
        float[] colour = mix(AMBER, BLUE, blue);
        double[] centre = eye(all.at(), camera);
        // Out of the one he came in, a chaser sees it as anybody does from outside.
        double in = within(centre, axes);
        double alpha = there * (0.85 - (aboard ? 0.4 * in : 0));
        double inside = (aboard ? 0.35 : 0) * there * in;
        Matrix4f drawn = nearer(pose, centre, Math.max(r[0], Math.max(r[1], r[2])));
        if (films.isEmpty() && WarpStorm.wall(drawn, centre, axes, t, alpha, inside, colour, now)) {
            return;
        }
        if (!wall(drawn, centre, axes, t, alpha, inside, all.radii(), colour, films, now)) {
            WarpGpu.wall(drawn, centre, axes, t, alpha, inside, 1, colour);
        }
    }

    /** The pose for something that may reach past the end of the view: all of it nearer and smaller by as much. */
    private static Matrix4f nearer(Matrix4f pose, double[] at, double size) {
        double k = near(at, size);
        return k >= 1 ? pose : new Matrix4f(pose).scale((float) k);
    }

    private static boolean wall(Matrix4f pose, double[] centre, double[][] axes, double t, double alpha, double inside,
            double[] radii, float[] colour, List<WarpBreach.Film> films, long now) {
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
                // Where it is on the wall as that is drawn now, whoever it was staged for.
                double[] h = f.hole();
                double[] d = {h[0] / radii[0], h[1] / radii[1], h[2] / radii[2]};
                double l = Math.max(1e-6, Math.sqrt(WarpBreach.dot(d, d)));
                double much = f.grip(now);
                double later = f.road().delay();
                shader.safeGetUniform("At" + holes).set((float) (d[0] / l), (float) (d[1] / l), (float) (d[2] / l),
                        (float) (BreachFilm.open(q) * much));
                shader.safeGetUniform("Of" + holes).set((float) (BreachFilm.push(q, later) * much),
                        (float) (BreachFilm.ripple(q, later) * much), f.stage().together() > 1 ? 0.92f : 1f,
                        (float) (BreachFilm.crack(q, later) * (q > 0 ? 1 : much)));
                cracks = Math.max(cracks, Math.min(1, f.la() / Math.sqrt(WarpBreach.dot(h, h)) * 1.55));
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

    /** Her own bubble: squeezed as she leans, flung wide as it bursts. */
    private static void hers(Matrix4f pose, Vec3 camera, WarpBreach.Film f, long now, double t, boolean aboard) {
        double q = f.q(now);
        // To those aboard her it was there all along.
        double left = f.chaser() && q < 0 ? 1 : BreachFilm.ownLeft(q) * f.much(now) * f.shown(now);
        if (left <= 0.004) {
            return;
        }
        double[] size = f.guestSize();
        double[] r = WarpMotion.bubbleRadii(size[0], size[1], size[2]);
        double squeeze = BreachFilm.ownSqueeze(q, f.road().delay());
        double wide = BreachFilm.ownSize(q) / squeeze;
        double along = BreachFilm.ownSize(q) * squeeze;
        WarpHull own = WarpBreach.own();
        double[] at = eye(f.guestAt(), camera);
        double[][] axes = {scaled(own.right(), r[0] * wide), scaled(own.up(), r[1] * wide),
            scaled(own.bow(), r[2] * along)};
        // From inside it, aboard her or with the camera close over her, it is thin.
        double in = aboard && f.chaser() ? 1 : within(at, axes);
        WarpGpu.wall(nearer(pose, at, r[2]), at, axes, t, left * (0.85 - 0.45 * in), 0.35 * left * in, 1, AMBER);
    }

    /** The light of the tear, and the sparks of the wall. */
    private static void torn(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now, boolean calm,
            boolean dim) {
        double q = f.q(now);
        double la = f.la();
        double[] at = eye(f.holeAt(), camera);
        double push = BreachFilm.push(q, f.road().delay()) * f.grip(now);
        lights.dot(at, la * (0.9 + 0.12 * WarpMotion.jolt(now / 1e9, 2)) * push, EMBER, 1);
        double flash = BreachFilm.flash(q) * (dim ? 0.25 : 1);
        if (flash > 0.004) {
            lights.dot(at, la * (2 + 7 * (1 - BreachFilm.flash(q))), TORN, flash * 1.1);
            lights.dot(at, la * 10, TORN_FAR, flash * (f.order() > 0 ? 0.5 : 1));
        }
        if (q <= 0 || q >= 3.2 || calm) {
            return;
        }
        double[] n = WarpBreach.off(f.road().out());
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
        double q = f.first(now);
        if (f.chaser() && q < 0) {
            return;
        }
        double wide = gap(f);
        double[] n = WarpBreach.off(f.road().out());
        double[] at = eye(f.holeAt(), camera);
        double push = BreachFilm.Bore.push(q) * f.grip(now);
        lights.dot(plus(at, n, -4), wide * (1.5 + 0.2 * WarpMotion.jolt(now / 1e9, 2)) * push, SEAMS, 1);
        double flash = BreachFilm.Bore.flash(q) * (dim ? 0.25 : 1);
        if (flash > 0.004) {
            lights.dot(plus(at, n, -wide * 0.3), wide * (2.2 + 3 * (1 - BreachFilm.Bore.flash(q))), BORED, flash);
            lights.dot(at, wide * 7, BORED_FAR, flash);
        }
    }

    /** The streak she comes through the wall with. */
    private static void through(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now) {
        double k = f.q(now) - 0.35;
        if (k <= -0.4 || k >= 1.6 || f.chaser() && !WarpCamera.on()) {
            return;
        }
        double[] at = eye(f.guestAt(), camera);
        lights.strip(plus(at, WarpBreach.off(f.pose().tan()), -f.la() * 2.4), at, f.la() * 0.24, MAGENTA, 0,
                0.6 * Math.exp(-Math.max(0, k) * 2));
    }

    /** How wide the gap in the tunnel's wall is, metres: as wide as the tunnel they come by. */
    private static double gap(WarpBreach.Film f) {
        return f.la() * 0.95;
    }

    /**
     * Both tunnels from outside them, as light: hers, and the one that swings in behind it, its head running up to her
     * wall and boring into it.
     */
    private static void tunnels(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f,
            WarpBreach.Together all, long now, double t) {
        double clock = f.clock(now);
        double l = f.stage().length();
        double la = f.la();
        double rh = gap(f);
        WarpHull own = WarpBreach.own();
        double push = BreachFilm.Bore.push(f.first(now)) * f.grip(now);
        double[] host = eye(f.hostAt(), camera);
        double unit = 48 / la;
        // As the other touches it, it rings from there.
        double[] knock = {clock > ChaseRoad.TOUCH ? 0.05 * push : 0, f.hole()[2], all.round()};
        tube(pose, host, new double[][] {own.right(), own.up(), own.bow()}, new Tube(-l * 13, l * 9, all.round(), 0, 1,
                0, new double[4], new double[] {0.03, unit * 0.03, -6}, knock, f.gone(now) ? 0 : 1.05), la, t, PIPE);
        double head = ChaseRoad.head(clock) * l;
        double[] away = WarpBreach.off(f.road().away());
        double[] in = scaled(away, -1);
        double[][] across = across(in);
        double[] hole = eye(f.holeAt(), camera);
        double[] front = plus(hole, away, head);
        double wave = la * 0.3 * WarpMotion.ease(0, l, head);
        tube(pose, front, new double[][] {across[0], across[1], in}, new Tube(-l * 10, 0, rh * 1.15, la * 1.6, 0.35,
                wave, new double[] {0.8 / l, 1.7, 0.7 / l, -1.3}, new double[] {0.05, unit * 0.05, -8},
                new double[] {0, 0, 1}, 1.5 * f.much(now)), la, t, HERS);
        lights.dot(front, rh * (1.8 + 0.3 * WarpMotion.jolt(t, 4)), HEAD, (0.5 + 0.7 * push) * f.much(now));
        if (clock > ChaseRoad.TOUCH) {
            lights.dot(hole, rh * 1.2, BITE, f.grip(now));
        }
    }

    /**
     * A tube of light.
     *
     * @param from where it ends behind, metres along it, negative
     * @param to where its head is
     * @param wide its radius
     * @param taper over how much of it, back from its head, it widens
     * @param point how wide it is at its head, of its radius
     * @param wave how far it winds from side to side, metres
     * @param wind how fast it winds: across by the metre and by the second, then up
     * @param ripple how much its radius ripples, and how fast by the metre and by the second
     * @param knock how hard it rings where it is struck, how far along that is, and how far it carries, metres
     * @param alpha how much of it there is
     */
    private record Tube(double from, double to, double wide, double taper, double point, double wave, double[] wind,
            double[] ripple, double[] knock, double alpha) {
    }

    private static void four(ShaderInstance shader, String name, double[] v) {
        shader.safeGetUniform(name).set((float) v[0], (float) v[1], (float) v[2], (float) v[3]);
    }

    private static void tube(Matrix4f pose, double[] at, double[][] axes, Tube tube, double la, double t,
            float[][] colours) {
        ShaderInstance shader = WarpShaders.soak;
        if (shader == null || tube.alpha() <= 0.002) {
            return;
        }
        try {
            WarpGpu.vector(shader, "At", at);
            WarpGpu.vector(shader, "Bx", axes[0]);
            WarpGpu.vector(shader, "By", axes[1]);
            WarpGpu.vector(shader, "Bz", axes[2]);
            shader.safeGetUniform("Reach").set((float) tube.from(), (float) tube.to());
            shader.safeGetUniform("Ends").set((float) (tube.from() / la), (float) (tube.to() / la));
            shader.safeGetUniform("Wide").set((float) tube.wide());
            shader.safeGetUniform("Taper").set((float) tube.taper(), (float) tube.point());
            shader.safeGetUniform("Sway").set((float) tube.wave(), 0f);
            four(shader, "Wind", tube.wind());
            WarpGpu.vector(shader, "Ripple", tube.ripple());
            WarpGpu.vector(shader, "Knock", tube.knock());
            shader.safeGetUniform("Guest").set((float) la);
            shader.safeGetUniform("Joiner").set((float) la);
            shader.safeGetUniform("Unit").set((float) (48 / la));
            shader.safeGetUniform("Time").set((float) (t % 1000));
            shader.safeGetUniform("Alpha").set((float) tube.alpha());
            shader.safeGetUniform("Inside").set(0f);
            shader.safeGetUniform("Cold").set(colours[0][0], colours[0][1], colours[0][2]);
            shader.safeGetUniform("Bright").set(colours[1][0], colours[1][1], colours[1][2]);
            for (int i = 0; i < MOST; i++) {
                shader.safeGetUniform("Meet" + i).set(1f, 0f, 0f);
                shader.safeGetUniform("Pull" + i).set(0f, 0f);
                shader.safeGetUniform("Soak" + i).set(1f, 0f, 0f, 0f);
            }
            WarpGpu.additive();
            grid = grid == null ? WarpGpu.grid(160, 56) : grid;
            // Kilometres of it: what is past the end of the view is brought in with all the rest.
            WarpGpu.draw(grid, nearer(pose, at, Math.max(-tube.from(), tube.to())), shader);
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
        } finally {
            WarpGpu.unclamp();
        }
    }

    /** The blocks of the tunnel's wall, shaken loose, thrown in and slotted back; solid, so before any light. */
    static void blocks(Matrix4f pose, Vec3 camera, long now, boolean calm) {
        if (calm || RenderPass.secondary()) {
            return;
        }
        WarpBreach.films(now);
        WarpBreach.Film f = WarpBreach.lead(now);
        if (f != null && f.way() == Warp.Kind.TRANSWARP && f.away() && f.chaser() && WarpBreach.outside(now)) {
            // The end of her tunnel, running off after her, falls to blocks.
            double fall = ChaseAway.off(f.fled(now)) - 1.05;
            if (fall > 0 && fall < 3) {
                double[] bow = WarpBreach.own().bow();
                run(pose, plus(eye(f.base(), camera), bow, f.stage().length() * 2.4), bow, f.stage().round() * 1.05,
                        new TranswarpMotion.Run(TranswarpMotion.Blocks.BLOWN_OUT, fall, 3, 0.7), 1);
            }
            return;
        }
        if (f == null || f.way() != Warp.Kind.TRANSWARP || f.much(now) < 1) {
            return;
        }
        double t = f.clock(now);
        double rh = gap(f);
        double[] hole = eye(f.holeAt(), camera);
        if (WarpBreach.outside(now)) {
            if (t > ChaseRoad.TOUCH - 0.1) {
                run(pose, hole, WarpBreach.off(f.road().away()), rh * 0.95, new TranswarpMotion.Run(
                        TranswarpMotion.Blocks.BLOWN_OUT, (t - ChaseRoad.TOUCH + 1.6) % 1.6, 1.6, 0.7), 0.9);
            }
            return;
        }
        double[] n = WarpBreach.off(f.road().out());
        if (f.chaser() && t < ChaseRoad.RIP) {
            // In the tunnel she comes by, what she bores through comes apart ahead of her.
            if (t > ChaseRoad.TOUCH && !f.torn()) {
                WarpHull own = WarpBreach.own();
                WarpGpu.blocks(pose, own.at(camera, 0, 0, f.la() * 3.2), own.right(), own.up(), own.bow(), f.la() * 1.1,
                        new TranswarpMotion.Run(TranswarpMotion.Blocks.DRAGGED_IN, t - ChaseRoad.TOUCH, 9, 0.6),
                        0.35 + 0.6 * WarpMotion.ease(ChaseRoad.TOUCH, ChaseRoad.RIP, t));
            }
            return;
        }
        double k = f.first(now);
        double push = BreachFilm.Bore.push(k);
        if (push > 0.05 && k < 0) {
            run(pose, plus(hole, n, -rh * 0.1), scaled(n, -1), rh * 0.8, new TranswarpMotion.Run(
                    TranswarpMotion.Blocks.BLOWN_OUT, t - ChaseRoad.TOUCH, 3.4, 0.25), 0.55);
        }
        if (k > 0 && k < 3) {
            run(pose, hole, WarpBreach.off(ChaseRoad.inward(f.road().out())), rh, new TranswarpMotion.Run(
                    TranswarpMotion.Blocks.BLOWN_OUT, k, 3, 1), 0.95);
        }
        double z = k - BreachFilm.Bore.shut(f.stage().together());
        if (z > -0.1 && z < 1.6) {
            run(pose, hole, n, rh, new TranswarpMotion.Run(TranswarpMotion.Blocks.BACK_IN_PLACE, z + 0.1, 3, 0.6), 1);
        }
    }

    private static void run(Matrix4f pose, double[] at, double[] ahead, double size, TranswarpMotion.Run run,
            double open) {
        double[][] across = across(ahead);
        WarpGpu.blocks(pose, at, across[0], across[1], ahead, size, run, open);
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
        WarpBreach.Film near = WarpBreach.lead(now);
        double q = near == null ? 0 : near.first(now);
        if (near != null && near.chaser() && q < 0) {
            // Still in her own: the wall she drives at is the light at the end of it.
            double light = near.grip(now) * (0.35 * WarpMotion.ease(-5, -3, q)
                    + 0.65 * BreachFilm.Bore.push(q));
            double[] eye = outside ? null : new double[] {(p.right() * h.length() - f.centre()[0]) / f.tunnel(),
                (p.up() * h.length() - f.centre()[1]) / f.tunnel(), p.along() * h.length() / f.tunnel()};
            return WarpGpu.tunnel(pose, h.right(), h.up(), h.bow(),
                    outside ? TranswarpSky.inTunnel(h, camera, f) : eye, t, Math.max(end, light), space);
        }
        double[] from = outside ? new double[] {camera.x, camera.y, camera.z}
                : WarpBreach.plus(h.centre(), WarpBreach.off(scaled(new double[] {p.right(), p.up(), p.along()},
                        h.length())));
        double[] eye = WarpBreach.on(scaled(WarpBreach.less(from, all.at()), 1 / all.round()));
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
        double lit = near.chaser() || q > 0 ? end : Math.max(end, 0.42 * WarpMotion.ease(-3, 0, q));
        return bored(pose, axes, eye, near, all.round(), t, lit, space, now);
    }

    private static boolean bored(Matrix4f pose, double[][] axes, double[] eye, WarpBreach.Film f,
            double wide, double t, double end, double alpha, long now) {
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
            double q = f.first(now);
            double much = f.grip(now);
            double shut = BreachFilm.Bore.shut(f.stage().together());
            double[] d = f.road().out();
            shader.safeGetUniform("Bore").set((float) d[0], (float) d[1], (float) (f.hole()[2] / wide),
                    (float) (gap(f) / wide));
            WarpGpu.vector(shader, "BoreFrom", f.road().away());
            shader.safeGetUniform("Open").set((float) (BreachFilm.Bore.open(q, shut) * much));
            shader.safeGetUniform("Seams").set((float) (BreachFilm.Bore.seams(q, shut) * much));
            shader.safeGetUniform("Square").set((float) BreachFilm.Bore.square(q, shut));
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

    // ---------------------------------------------------------------------------------------------------------------
    // The stream

    /**
     * How much of the stream the main ship flies in is there while others come to it: all of it from when their chase
     * is told. That is 17 s before the first is in it, four more than the Movie's film of it has.
     */
    static double streamed(WarpBreach.Film near, long now) {
        return near.much(now) * near.shown(now);
    }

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
        if (all == null || shader == null) {
            return 1;
        }
        WarpBreach.Film near = WarpBreach.lead(now);
        double come = near == null || WarpMates.guests() ? 1 : streamed(near, now);
        // However early in her trip they come, it is in her stream that they find her.
        double much = near == null ? alpha * come : Math.max(alpha, 1) * come;
        // Once she is out of sight with it, whoever was after her is in nobody's stream but her own.
        double hers = near != null && near.away() && near.chaser()
                ? WarpMotion.ease(ChaseAway.GONE, ChaseAway.LAST, near.fled(now)) : 1 - come;
        if (much <= 0.002 || near != null && near.gone(now)) {
            return hers;
        }
        double joiner = near == null ? WarpMotion.shipLength(all.size()[0], all.size()[1], all.size()[2]) : near.la();
        double l = ChaseBerths.stage(all.size(), joiner);
        WarpHull own = WarpBreach.own();
        double[] at = eye(all.at(), camera);
        double[] on = WarpBreach.on(at);
        try {
            WarpGpu.vector(shader, "At", at);
            WarpGpu.vector(shader, "Bx", own.right());
            WarpGpu.vector(shader, "By", own.up());
            WarpGpu.vector(shader, "Bz", own.bow());
            shader.safeGetUniform("Reach").set((float) (ASTERN * l), (float) (AHEAD * l));
            shader.safeGetUniform("Ends").set((float) (ASTERN * l / joiner), (float) (AHEAD * l / joiner));
            shader.safeGetUniform("Wide").set((float) all.round());
            shader.safeGetUniform("Taper").set((float) (l * 2.2), 0.5f);
            // It winds only astern of her, and lies still where she flies in it.
            shader.safeGetUniform("Sway").set((float) (joiner * 0.12), (float) l);
            four(shader, "Wind", new double[] {0.5 / l, 1.1, 0.45 / l, -1});
            WarpGpu.vector(shader, "Ripple", new double[] {0.035, 2.1 / joiner, -5});
            WarpGpu.vector(shader, "Knock", new double[] {0, 0, 1});
            shader.safeGetUniform("Guest").set((float) joiner);
            shader.safeGetUniform("Joiner").set((float) joiner);
            shader.safeGetUniform("Unit").set((float) (48 / joiner));
            shader.safeGetUniform("Time").set((float) (t % 1000));
            shader.safeGetUniform("Alpha").set((float) much);
            shader.safeGetUniform("Inside").set((float) WarpMotion.ease(1.15, 0.9, Math.hypot(on[0], on[1])
                    / all.round()));
            shader.safeGetUniform("Cold").set(0.12f, 0.42f, 1f);
            shader.safeGetUniform("Bright").set(0.62f, 0.9f, 1f);
            for (int i = 0; i < MOST; i++) {
                double[] d = {1, 0};
                double along = 0;
                double pull = 0;
                double ring = 0;
                double soaked = 0;
                if (i < all.guests().size()) {
                    double[] g = all.guests().get(i).middle();
                    double off = Math.max(1e-6, Math.hypot(g[0], g[1]));
                    d = new double[] {g[0] / off, g[1] / off};
                    along = g[2];
                    soaked = 0.95 * 0.65;
                    for (WarpBreach.Film f : WarpBreach.films(now)) {
                        if (f.guest == all.ids().get(i)) {
                            double q = f.q(now);
                            d = f.road().out();
                            along = f.hole()[2];
                            pull = BreachFilm.Soak.reach(q) * f.grip(now);
                            // All of it calms down together, however late the last of them came.
                            double first = f.first(now);
                            ring = BreachFilm.Soak.melt(q) * (1 - WarpMotion.ease(9.4, 14, first));
                            soaked = BreachFilm.Soak.colour(q) * (1 - 0.35 * WarpMotion.ease(8.4, 14, first));
                        }
                    }
                }
                shader.safeGetUniform("Meet" + i).set((float) d[0], (float) d[1], (float) along);
                shader.safeGetUniform("Pull" + i).set((float) pull, (float) ring);
                shader.safeGetUniform("Soak" + i).set((float) d[0], (float) d[1], (float) (along * 48 / joiner),
                        (float) soaked);
            }
            WarpGpu.additive();
            grid = grid == null ? WarpGpu.grid(160, 56) : grid;
            WarpGpu.draw(grid, nearer(pose, at, -ASTERN * l), shader);
            return hers;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return 1;
        } finally {
            WarpGpu.unclamp();
        }
    }

    /** The light she comes in: a comet's, that melts into the stream. */
    private static void comet(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now,
            double t) {
        WarpBreach.StandIn other = WarpBreach.standIn();
        if (f.chaser() || other != null && other.engineHas(f.guest)) {
            // One this client has is drawn with her own light, like anybody in the lane.
            return;
        }
        double q = f.q(now);
        double[][] a = f.pose().axes();
        WarpHull h = new WarpHull(f.guestAt(), WarpBreach.off(a[0]), WarpBreach.off(a[1]), WarpBreach.off(a[2]),
                f.guestSize());
        double[] at = eye(f.guestAt(), camera);
        double la = h.length();
        double tail = BreachFilm.Soak.tail(q) * la;
        WarpGpu.skin(nearer(pose, at, tail + la), h, at, WarpWindows.outline(null, null, h), 1, t, tail,
                BreachFilm.Soak.comet(q) * f.much(now), 1);
    }

    /** Her colour, running back along the stream from where she went in. */
    private static void soaking(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, WarpBreach.Together all,
            long now) {
        double q = f.q(now);
        double melt = BreachFilm.Soak.melt(q);
        double left = 0.75 * (1 - WarpMotion.ease(0.75, 1, melt) * 0.6) * (1 - WarpMotion.ease(8.4, 12.6, f.first(now)))
                * f.grip(now);
        if (melt <= 0.02 || left <= 0.004) {
            return;
        }
        double turn = ChaseBerths.round(Warp.Kind.RIPTIDE, f.berth());
        double z = f.hole()[2];
        for (int j = 0; j < 7; j++) {
            double a = turn + (j - 3) * 0.16;
            double run = f.stage().length() * (1.1 + 0.25 * (j * 7 % 4)) * melt;
            double out = all.round() * 1.02;
            double from = z - run * 0.1;
            double[] head = {Math.cos(a) * out * 1.01, Math.sin(a) * out * 1.01, from};
            double[] end = {Math.cos(a) * out, Math.sin(a) * out, from - run};
            lights.strip(eye(WarpBreach.plus(f.hostAt(), WarpBreach.off(end)), camera),
                    eye(WarpBreach.plus(f.hostAt(), WarpBreach.off(head)), camera), f.la() * 0.05, SOAKED, 0, left);
        }
    }

    /** What she throws up as she goes through the stream's skin. */
    private static void wash(WarpGpu.Lights lights, Vec3 camera, WarpBreach.Film f, long now, boolean calm) {
        double q = f.q(now);
        double la = f.la();
        double[] at = eye(f.holeAt(), camera);
        double reach = BreachFilm.Soak.reach(q) * f.grip(now);
        lights.dot(at, la * reach, WET, reach);
        if (!calm && !f.away()) {
            drops(lights, at, WarpBreach.off(f.road().out()), la, BreachFilm.Soak.wash(q));
        }
    }

    /**
     * Drops of light thrown up.
     *
     * @param n the way they are thrown, unit
     * @param la how big it is, metres
     * @param wash its clock
     */
    private static void drops(WarpGpu.Lights lights, double[] at, double[] n, double la, double wash) {
        if (wash <= 0 || wash >= 2.4) {
            return;
        }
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
