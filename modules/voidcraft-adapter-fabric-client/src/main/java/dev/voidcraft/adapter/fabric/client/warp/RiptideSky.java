package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Her crew's sky in the bridge demo Movie's third warp, Riptide, in {@code voidcraft:space}'s sky pass, so that every
 * window and the forward viewscreen show it: her light running back past the windows, the water ahead that she dives
 * into, its splash as they go under, warp space with her light grown into the stream that carries her, and the water
 * she comes up out of.
 */
final class RiptideSky {

    private static final float[] AMBER = {1f, 0.56f, 0.2f};
    private static final float[] BLUE = {0.45f, 0.75f, 1f};
    private static final float[] JOIN = {1f, 0.62f, 0.3f};
    private static final float[] WARM_DROP = {1f, 0.62f, 0.26f};
    private static final float[] COLD_DROP = {0.62f, 0.86f, 1f};
    /** How many streaks of her light run back past the windows. */
    private static final int STREAKS = 34;

    private RiptideSky() {
    }

    /** @return whether Riptide has its shaders; without them the ordinary warp stands in */
    static boolean ready() {
        return WarpShaders.water != null && WarpShaders.splash != null && WarpShaders.skin != null
                && WarpShaders.stream != null && WarpShaders.sky != null;
    }

    /** @return whether the player's own ship is on a Riptide now */
    static boolean on(long now) {
        WarpVisuals v = WarpClient.visuals();
        return v.way() == Warp.Kind.RIPTIDE && v.underWay(now);
    }

    /** @return the trail and the stream of the player's own ship now */
    static RiptideMotion.Stream stream(long now) {
        WarpVisuals v = WarpClient.visuals();
        return v.warpSpace(now) > 0 ? RiptideMotion.stream(v.secondsSinceJump(now), v.secondsToDropOut(now))
                : RiptideMotion.Stream.NONE;
    }

    /** @return how she is moving now, as her crew feel it */
    private static RiptideMotion.Pose pose(long now, boolean calm) {
        WarpVisuals v = WarpClient.visuals();
        double t = now / 1e9;
        double sway = WarpLook.sway();
        double q = v.catchClock(now);
        double k = v.snapClock(now);
        return q >= 0 ? RiptideMotion.arrival(q, t, sway, calm)
                : RiptideMotion.departure(Double.isNaN(k) ? -RiptideMotion.SPIN_UP_SECONDS : k, t, sway, calm);
    }

    /** Turns the whole sky as she rolls and wanders before and after the jump; warp space leans by itself. */
    static void turn(PoseStack poses) {
        long now = System.nanoTime();
        WarpVisuals v = WarpClient.visuals();
        if (!on(now) || !ready() || v.warpSpace(now) > 0 || WarpCamera.on() && !RenderPass.secondary()
                || AccessibilityHolder.get().motionReduced()) {
            return;
        }
        double[] bow = WarpClient.aboardHeading().orElse(null);
        if (bow == null) {
            return;
        }
        double t = now / 1e9;
        double amount = v.swayAmount(now) * WarpLook.sway();
        poses.mulPose(new Quaternionf().rotateAxis((float) (WarpMotion.wob(t * 0.4, 3) * 0.03 * amount), 0, 1, 0)
                .rotateAxis((float) (WarpMotion.wob(t * 0.35, 6) * 0.02 * amount), (float) -bow[1], 0, (float) bow[0])
                .rotateAxis((float) (-0.8 * pose(now, false).roll()), (float) bow[0], 0, (float) bow[1]));
    }

    /**
     * @param pose the sky pass's pose
     * @param travel her heading, level (x, z)
     * @param space how much of the sky is warp space
     * @param camera the camera this pass draws from
     * @param outside whether it is the Warp camera: her light and the water are then drawn in the world
     * @return whether it was drawn; false when the shaders are not loaded
     */
    static boolean draw(Matrix4f pose, double[] travel, double space, Vec3 camera, boolean outside) {
        if (!ready()) {
            return false;
        }
        boolean[] drew = new boolean[1];
        MovieSky.closer(() -> drew[0] = paint(pose, travel, space, camera, outside));
        return drew[0];
    }

    private static boolean paint(Matrix4f pose, double[] travel, double space, Vec3 camera, boolean outside) {
        long now = System.nanoTime();
        WarpVisuals v = WarpClient.visuals();
        boolean calm = AccessibilityHolder.get().motionReduced();
        double t = TranswarpSky.seconds(now, calm);
        Minecraft client = Minecraft.getInstance();
        Optional<WarpHull> hull = client.player == null ? Optional.empty()
                : WarpHold.aboard(client.player).flatMap(id -> WarpHull.of(client.level, id, false));
        WarpHull h = hull.orElseGet(() -> new WarpHull(new double[] {camera.x, camera.y, camera.z},
                new double[] {travel[1], 0, -travel[0]}, new double[] {0, 1, 0}, new double[] {travel[0], 0, travel[1]},
                new double[] {20, 12, 60}));
        double la = h.length();
        try {
            if (space > 0) {
                double[] ahead = {travel[0], 0, travel[1]};
                double[][] lean = WarpStorm.lean(MovieSky.lean(new double[] {-travel[1], 0, travel[0]},
                        new double[] {0, 1, 0}, ahead,
                        now / 1e9, calm ? 0 : WarpLook.sway()), now);
                if (!WarpStorm.sky(pose, lean, t, space, false, now)
                        && !WarpGpu.sky(pose, lean[0], lean[1], lean[2], t, space)) {
                    return false;
                }
                double[] eye = new double[2];
                if (outside) {
                    // Where the Warp camera stands in the stream, on the sky's own axes.
                    double[] middle = h.at(camera, 0, 0, 0);
                    for (int a = 0; a < 3; a++) {
                        eye[0] -= middle[a] * lean[0][a] / la;
                        eye[1] -= middle[a] * lean[1][a] / la;
                    }
                }
                WarpStorm.rapids(pose, lean, eye, space, now);
            }
            if (outside) {
                return true;
            }
            WarpGpu.Lights lights = new WarpGpu.Lights();
            double k = v.snapClock(now);
            double q = v.catchClock(now);
            RiptideMotion.Pose p = pose(now, calm);
            if (space > 0) {
                double[] middle = MovieSky.off(h, new double[] {0, 0, WarpMotion.BRIDGE_BACK}, la);
                RiptideMotion.Stream s = stream(now);
                RiptideMotion.Water through = RiptideMotion.through(k);
                if (through != null) {
                    // It faces them, and is thrown back past them.
                    splash(pose, lights, h,
                            MovieSky.off(h, new double[] {0, 0, through.along() + WarpMotion.BRIDGE_BACK}, la), la,
                            through, 0, -1);
                }
                WarpGpu.stream(pose, middle, h, 0, t, -9, 0.35, trailRadius(h, la), s.trail() * (1 - 0.72 * s.stream())
                        * 0.35 * 1.25, true);
                double alone = WarpBreachLook.stream(pose, camera, t, s.stream() * 1.2, now);
                WarpGpu.stream(pose, middle, h, 1, t, -11, 3.6, 0.8, s.stream() * 1.2 * alone, true);
                rush(lights, h, middle, la, t, 1 - 0.9 * s.stream());
                if (s.join() > 0.01) {
                    lights.dot(MovieSky.off(h, new double[] {0, 0, WarpMotion.BRIDGE_BACK - 0.6}, la),
                            la * 1.7 * s.join(), JOIN, s.join() * 0.8, 0.3);
                }
            } else {
                boolean in = !(q >= 0);
                RiptideMotion.Water water = in ? RiptideMotion.wayIn(k, true) : RiptideMotion.wayOut(q);
                if (water != null) {
                    double along = RiptideMotion.fromBridge(water.along(), p);
                    splash(pose, lights, h, MovieSky.off(h, new double[] {-p.right(), -p.up(), along}, la), la, water,
                            in ? 0 : neck(p, h, la), 1);
                }
                if (in && !Double.isNaN(k)) {
                    rush(lights, h, MovieSky.off(h, new double[] {0, 0, WarpMotion.BRIDGE_BACK}, la), la, t, p.light());
                }
            }
            lights.draw(pose);
            return true;
        } finally {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
        }
    }

    /** How wide her trail is at her, in her lengths. */
    static double trailRadius(WarpHull h, double la) {
        return Math.max(h.size()[0] * 0.42, la * 0.16) / la;
    }

    /** How long the neck of water behind her is, in her lengths: from the water to a little inside her stern. */
    static double neck(RiptideMotion.Pose p, WarpHull h, double la) {
        return Math.max(0.05, p.along() - h.size()[2] * 0.42 / la - RiptideMotion.WATER_BEHIND);
    }

    /**
     * One water with its splash and the droplets it throws: the same from her bridge and from outside.
     *
     * @param pose the pose
     * @param lights where its droplets are gathered
     * @param h the hull whose axes it lies on
     * @param at its middle, camera-relative
     * @param la one of her lengths, metres
     * @param water how it is now
     * @param neck how long the neck behind her is, her lengths, 0 for none
     * @param way 1 along her bow, -1 for the splash that faces her crew
     */
    static void splash(Matrix4f pose, WarpGpu.Lights lights, WarpHull h, double[] at, double la,
            RiptideMotion.Water water, double neck, double way) {
        double[] right = scaled(h.right(), way);
        double[] bow = scaled(h.bow(), way);
        double size = la * water.size();
        WarpGpu.water(pose, at, right, h.up(), bow, size, water, neck);
        if (water.drops() <= 0.01) {
            return;
        }
        for (int i = 0; i < RiptideMotion.DROPS; i++) {
            RiptideMotion.Drop d = RiptideMotion.drop(i, water);
            if (d == null) {
                continue;
            }
            float cold = (float) d.cold();
            float[] c = new float[3];
            for (int a = 0; a < 3; a++) {
                c[a] = WARM_DROP[a] + (COLD_DROP[a] - WARM_DROP[a]) * cold;
            }
            // The strips are half as bright again as their colour already, as the Movie's are.
            lights.strip(point(at, right, h.up(), bow, d.from(), size), point(at, right, h.up(), bow, d.to(), size),
                    size * d.width(), c, 0, d.bright());
        }
    }

    /** Her light running back past the windows (movie.js {@code rush}). */
    private static void rush(WarpGpu.Lights lights, WarpHull h, double[] middle, double la, double t, double light) {
        if (light <= 0.01) {
            return;
        }
        double round = Math.max(h.size()[0], h.size()[1] * 1.5) * 0.5 + la * 0.05;
        for (int i = 0; i < STREAKS; i++) {
            double a = chance(i, 1) * 6.283;
            double u = t * (0.75 + 0.6 * chance(i, 2)) + chance(i, 3);
            u -= Math.floor(u);
            double z = la * (2.6 - 3.4 * u);
            double r = round * (0.95 + 1.1 * chance(i, 4)) * (1 + 0.25 * u);
            double[] by = {Math.cos(a) * r, Math.sin(a) * r * 0.8, z};
            double[] to = point(middle, h.right(), h.up(), h.bow(), by, 1);
            by[2] -= la * (0.35 + 0.7 * chance(i, 5));
            lights.strip(point(middle, h.right(), h.up(), h.bow(), by, 1), to, la * (0.006 + 0.012 * chance(i, 6)),
                    chance(i, 7) > 0.35 ? AMBER : BLUE, 0, 0.75 * light * Math.sin(u * Math.PI));
        }
    }

    private static double chance(int i, int which) {
        double x = Math.sin(i * 57.3 + which * 19.1) * 43758.5;
        return x - Math.floor(x);
    }

    private static double[] point(double[] at, double[] right, double[] up, double[] bow, double[] by, double k) {
        double[] out = new double[3];
        for (int a = 0; a < 3; a++) {
            out[a] = at[a] + (right[a] * by[0] + up[a] * by[1] + bow[a] * by[2]) * k;
        }
        return out;
    }

    private static double[] scaled(double[] v, double k) {
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }
}
