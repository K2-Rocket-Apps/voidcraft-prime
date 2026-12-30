package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.WarpMotion;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * The bridge demo Movie's third warp, Riptide, in the world: what everyone sees of a ship going or coming by it, and
 * what the Warp camera sees of the player's own. Going, strands of light wrap round her hull and stream off astern,
 * space ahead of her lies like still water, and she dives through it and is gone in the splash. Coming, the water
 * behind her place rises, she comes up out of it, and the neck of water she draws after her pinches and lets go. Under
 * way she trails her light like a comet until, on a long trip, it closes into a stream round her.
 */
final class RiptideOutside implements WarpPainter {

    static final WarpPainter PAINTER = new RiptideOutside();

    /** The light the water throws on her as she breaks it. */
    private static final float[] SPLASH = {0.45f, 0.8f, 1f};
    private static final float[] JOIN = {1f, 0.62f, 0.3f};
    private static final float[] ENGINE = {1f, 0.5f, 0.16f};

    private RiptideOutside() {
    }

    @Override
    public double arrivalSeconds() {
        return RiptideMotion.ARRIVAL_SECONDS;
    }

    private static RiptideMotion.Pose pose(double clock, boolean in, long nanos, boolean calm) {
        double t = nanos / 1e9;
        return in ? RiptideMotion.departure(clock, t, WarpLook.sway(), calm)
                : RiptideMotion.arrival(clock, t, WarpLook.sway(), calm);
    }

    /** @return how she is drawn under way, from the Warp camera */
    static RiptideMotion.Pose underWay(long nanos, boolean calm) {
        return WarpMates.leaving(WarpStorm.thrown(RiptideMotion.underWay(WarpMates.since(nanos,
                WarpClient.visuals().secondsSinceJump(nanos)), WarpMates.clock(nanos),
                RiptideSky.stream(nanos).stream(), WarpLook.sway(), calm), nanos), nanos);
    }

    static double[] drawn(WarpHull by, RiptideMotion.Pose p) {
        double la = by.length();
        return new double[] {p.right() * la, p.up() * la, p.along() * la, p.stretch(), p.visible() ? 1 : 0, p.roll()};
    }

    @Override
    public double[] drawn(WarpHull by, double clock, boolean in, long nanos, boolean calm) {
        return drawn(by, pose(clock, in, nanos, calm));
    }

    private static double amount(double clock, boolean in) {
        return in ? WarpMotion.ease(-3.1, -1.9, clock)
                * (1 - WarpMotion.ease(1.2, RiptideMotion.DEPARTURE_SECONDS, clock))
                : WarpMotion.ease(-1.2, -0.5, clock) * (1 - WarpMotion.ease(2, RiptideMotion.ARRIVAL_SECONDS, clock));
    }

    @Override
    public double through(boolean in) {
        return water(in);
    }

    @Override
    public float[] shine(double clock, boolean in, boolean dim) {
        double flash = clock > 0 ? 4 * Math.exp(-3 * clock) : 0;
        float f = (float) (flash > 0.48 ? flash * (dim ? 0.25 : 1) : 0);
        return new float[] {f * SPLASH[0], f * SPLASH[1], f * SPLASH[2]};
    }

    private static double water(boolean in) {
        return in ? RiptideMotion.WATER_AHEAD : RiptideMotion.WATER_BEHIND;
    }

    @Override
    public void picture(WorldRenderContext context, Vec3 camera, Long ship, WarpHull by, WarpHull hull, double clock,
            boolean in, long now, boolean calm, boolean dim) {
        double la = by.length();
        double seen = amount(clock, in);
        double near = WarpLight.nearness(by.at(camera, 0, 0, 0), la);
        WarpLight.corners(seen * near);
        WarpLight.glow(seen * near);
        double[] water = by.at(camera, 0, 0, la * water(in));
        if (!calm) {
            WarpLight.ripple(context, water, la, WarpLook.pull(), clock);
        }
        RiptideMotion.Pose p = pose(clock, in, now, calm);
        if (hull == null || !p.visible() || seen <= 0.004) {
            return;
        }
        double[] o = drawn(by, p);
        double[] centre = hull.at(camera, o[0], o[1], o[2]);
        double plane = 0;
        for (int a = 0; a < 3; a++) {
            plane += (water[a] - centre[a]) * hull.bow()[a];
        }
        WarpHull turned = TranswarpOutside.rolled(hull, p.roll());
        boolean cut = cuts(clock, in) && (Math.abs(plane) < (hull.size()[2] / 2 + 1) * Math.max(1, p.stretch())
                || (in ? plane < 0 : plane > 0));
        if (cut) {
            WarpLight.cut(context, turned, centre, p.stretch(), plane, in ? 1 : -1);
        }
        WarpLight.hull(context, ship, turned, centre, p.stretch(), now / 1e9, new WarpLight.HullLight(seen,
                WarpLight.KEY_SPACE, WarpLight.SIDE_SPACE, WarpLight.RIM, new double[] {0, la * 0.5, plane + la * 0.2},
                shine(clock, in, dim)), cut ? plane : Double.NaN, in ? 1 : -1);
        if (!cut && p.stretch() < 1.05) {
            WarpWindows.draw(context, Minecraft.getInstance().level, ship, seen);
        }
    }

    @Override
    public void draw(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, Long ship, WarpHull by, WarpHull hull,
            double clock, boolean in, long now, boolean calm, boolean dim) {
        double la = by.length();
        RiptideMotion.Pose p = pose(clock, in, now, calm);
        RiptideMotion.Water water = in ? RiptideMotion.wayIn(clock, false) : RiptideMotion.wayOut(clock);
        if (water != null) {
            RiptideSky.splash(pose, lights, by, by.at(camera, 0, 0, la * water.along()), la, water,
                    in ? 0 : RiptideSky.neck(p, hull == null ? by : hull, la), 1);
        }
        if (hull == null || !p.visible()) {
            return;
        }
        double[] o = drawn(by, p);
        if (p.light() > 0.01) {
            skin(pose, camera, ship, hull, o, now, calm, p, 1.1, 1.05 * 1.15);
        }
        double stern = o[2] - hull.size()[2] * 0.5 * p.stretch();
        if (in ? stern < la * water(true) : stern > la * water(false)) {
            MovieOutside.engines(lights, TranswarpOutside.rolled(hull, p.roll()), camera, o, p.engines(),
                    amount(clock, in), ENGINE);
        }
    }

    private static void skin(Matrix4f pose, Vec3 camera, Long ship, WarpHull hull, double[] o, long now, boolean calm,
            RiptideMotion.Pose p, double tail, double bright) {
        WarpGpu.skin(pose, TranswarpOutside.rolled(hull, p.roll()), hull.at(camera, o[0], o[1], o[2]),
                WarpWindows.outline(Minecraft.getInstance().level, ship, hull), p.stretch(),
                TranswarpSky.seconds(now, calm),
                tail * hull.length(), p.light() * bright, p.reveal());
    }

    @Override
    public void underWayPicture(WorldRenderContext context, Vec3 camera, Long ship, WarpHull rest, long now,
            double left, boolean calm) {
        RiptideMotion.Pose p = underWay(now, calm);
        WarpMates.Placed placed = WarpMates.placed(rest, drawn(rest, p), now);
        WarpHull h = placed.hull();
        double[] o = placed.o();
        WarpLight.corners(1);
        WarpLight.hull(context, ship, TranswarpOutside.rolled(h, p.roll()), h.at(camera, o[0], o[1], o[2]), p.stretch(),
                now / 1e9, WarpStorm.lit(new WarpLight.HullLight(p.visible() ? 1 : 0, WarpLight.KEY_WARP,
                        WarpLight.SIDE_WARP, WarpLight.RIM, new double[] {0, h.length() * 0.5, h.length() * 12},
                        new float[] {0, 0, 0}), h, WarpStorm.spray(), now),
                Double.NaN, 0);
        if (p.visible() && p.stretch() < 1.05) {
            WarpWindows.draw(context, Minecraft.getInstance().level, ship, 1);
        }
    }

    @Override
    public void underWayLights(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, Long ship, WarpHull rest, long now,
            boolean calm) {
        RiptideMotion.Pose p = underWay(now, calm);
        if (!p.visible()) {
            return;
        }
        WarpMates.Placed placed = WarpMates.placed(rest, drawn(rest, p), now);
        WarpHull h = placed.hull();
        double[] o = placed.o();
        double la = h.length();
        double t = TranswarpSky.seconds(now, calm);
        RiptideMotion.Stream s = RiptideSky.stream(now);
        double[] middle = h.at(camera, 0, 0, 0);
        WarpGpu.stream(pose, middle, h, 0, t, -9, 0.35, RiptideSky.trailRadius(h, la),
                s.trail() * (1 - 0.72 * s.stream()) * 0.9 * 1.25, false);
        if (!WarpMates.drawing()) {
            // However many ride in it, it is one stream.
            double alone = WarpBreachLook.stream(pose, camera, t, s.stream() * 1.15, now);
            WarpGpu.stream(pose, middle, h, 1, t, -11, 3.6, 0.8, s.stream() * 1.15 * alone, false);
        }
        skin(pose, camera, ship, h, o, now, calm, p, 1.7 + 0.5 * s.stream(), (1.05 - 0.35 * s.stream()) * 1.15);
        MovieOutside.engines(lights, TranswarpOutside.rolled(h, p.roll()), camera, o, p.engines(), 1, ENGINE);
        WarpStorm.sparks(lights, h, camera, o, false, WarpStorm.spray(), now);
        if (s.join() > 0.01 && !WarpMates.drawing()) {
            lights.dot(h.at(camera, 0, 0, -la * 0.6), la * 1.7 * s.join(), JOIN, s.join() * 0.8, 0.3);
        }
    }

    @Override
    public boolean cuts(double clock, boolean in) {
        return in ? clock > -0.9 && clock < 0.5 : clock > -RiptideMotion.BURST_SECONDS && clock < 1.6;
    }

    @Override
    public double rattle(WarpHull by, Vec3 camera, double clock, boolean in) {
        double[] at = by.at(camera, 0, 0, by.length() * water(in));
        double far = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        return RiptideMotion.rattle(clock) / (1 + Math.max(0, far / (by.length() * 1.6 * 7) - 1));
    }
}
