package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.model.warp.Warp;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * The bridge demo Movie's transwarp in the world: what everyone sees of a ship going or coming by it, and what the Warp
 * camera sees of the player's own. Going, space cracks into blocks ahead of her, a hole is torn in it, the blocks are
 * dragged down it and she after them, long and twisting, cut off at its edge as she goes through; the blocks fly back,
 * slot in, and a square of light runs out over the seam. Coming, the hole bursts open behind the place she comes to and
 * throws her out with the blocks. {@link MovieOutside} finds the ships and keeps their clocks.
 */
final class TranswarpOutside implements WarpPainter {

    static final WarpPainter PAINTER = new TranswarpOutside();

    static final float[] KEY_TUNNEL = {0.36f, 0.2f, 0.42f};
    static final float[] SIDE_TUNNEL = {0.95f, 0.24f, 0.8f};
    static final float[] RIM = {0.9f, 0.3f, 0.75f};
    private static final float[] ENGINE = {1f, 0.42f, 0.7f};
    private static final float[] WASH = {1f, 0.55f, 0.9f};
    private static final float[] PROW = {0.5f, 0.16f, 0.42f};

    private TranswarpOutside() {
    }

    /**
     * The hull her holes are measured by. A ship going is there to be measured; one coming is not until she is out, so
     * the way out is made to the size the server gives, and stays that size.
     */
    static WarpHull measure(Warp.Event event, WarpHull rest, boolean arriving) {
        if (!arriving && rest != null) {
            return rest;
        }
        double r = event.radius();
        return new WarpHull(new double[] {event.x(), event.y(), event.z()},
                new double[] {event.headingZ(), 0, -event.headingX()}, new double[] {0, 1, 0},
                new double[] {event.headingX(), 0, event.headingZ()}, new double[] {r * 0.6, r * 0.4, r * 1.8});
    }

    /** @return {right, up, along} in metres, her stretch, 1 to draw her or 0 to hide her, her roll in radians */
    static double[] drawn(WarpHull by, TranswarpMotion.Pose p) {
        double la = by.length();
        return new double[] {p.right() * la, p.up() * la, p.along() * la, p.stretch(), p.visible() ? 1 : 0, p.roll()};
    }

    /** @return how she is drawn in the tunnel, thrown about in turbulence */
    static TranswarpMotion.Pose underWay(long nanos, boolean calm) {
        return WarpMates.entered(WarpStorm.thrown(TranswarpMotion.underWay(WarpMates.clock(nanos), WarpLook.sway(),
                calm), nanos), nanos);
    }

    /** @return how she is drawn, going or coming */
    static TranswarpMotion.Pose pose(double clock, boolean in, long nanos, boolean calm) {
        double t = nanos / 1e9;
        return in ? TranswarpMotion.departure(clock, t, WarpLook.sway(), calm)
                : TranswarpMotion.arrival(clock, t, WarpLook.sway(), calm);
    }

    @Override
    public double arrivalSeconds() {
        return TranswarpMotion.ARRIVAL_SECONDS;
    }

    @Override
    public double[] drawn(WarpHull by, double clock, boolean in, long nanos, boolean calm) {
        return drawn(by, pose(clock, in, nanos, calm));
    }

    @Override
    public boolean cuts(double clock, boolean in) {
        return in ? clock > -1.1 && clock < 0.2 : clock > 0 && clock < 2;
    }

    @Override
    public double rattle(WarpHull by, Vec3 camera, double clock, boolean in) {
        double[] hole = by.at(camera, 0, 0,
                by.length() * (in ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND));
        // The hole bursting open, or slammed shut.
        return WarpMotion.rattle(in ? clock - 1 : clock + 0.35, Math.sqrt(hole[0] * hole[0] + hole[1] * hole[1]
                + hole[2] * hole[2]), by.length() * 1.2);
    }

    @Override
    public double through(boolean in) {
        return in ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND;
    }

    @Override
    public float[] shine(double clock, boolean in, boolean dim) {
        TranswarpMotion.Blow blow = TranswarpMotion.blow(in ? clock : Double.NaN, in ? Double.NaN : clock, false);
        double open = (in ? TranswarpMotion.wayIn(clock) : TranswarpMotion.wayOut(clock)).open();
        double knock = blow == null ? 0 : blow.strength() * Math.exp(-blow.clock() * 3);
        float glow = (float) ((knock > 0.12 ? knock * 4 : open * (in ? 1.6 : 1.8)) * (dim && knock > 0.12 ? 0.25 : 1));
        return new float[] {glow, 0.38f * glow, 0.9f * glow};
    }

    /** @return how much of this warp there is to see now, 0 to 1, for the glow and the corners */
    private static double amount(double clock, boolean in) {
        return in ? WarpMotion.ease(-3.4, -1.9, clock)
                * (1 - WarpMotion.ease(2, TranswarpMotion.DEPARTURE_SECONDS, clock))
                : WarpMotion.ease(-2.2, -1, clock) * (1 - WarpMotion.ease(3.2, TranswarpMotion.ARRIVAL_SECONDS, clock));
    }

    /**
     * What is done to the picture before any of the warp is drawn on it: her hull ended at the hole and lit by it, and
     * the picture broken into tiles at each blow.
     *
     * @param ship her id, null when she is not known yet
     * @param by the hull her holes are measured by
     * @param hull her own hull at rest, null when she is not here yet
     */
    @Override
    public void picture(WorldRenderContext context, Vec3 camera, Long ship, WarpHull by, WarpHull hull, double clock,
            boolean in, long now, boolean calm, boolean dim) {
        double la = by.length();
        double seen = amount(clock, in);
        double near = WarpLight.nearness(by.at(camera, 0, 0, 0), la);
        WarpLight.corners(seen * near);
        WarpLight.glow(seen * near);
        TranswarpMotion.Blow blow = TranswarpMotion.blow(in ? clock : Double.NaN, in ? Double.NaN : clock, false);
        if (blow != null && !calm) {
            WarpLight.tiles(context, by.at(camera, 0, 0, blow.along() * la), blow.size() * la,
                    blow.thrown() * WarpLook.pull(), blow.clock());
        }
        TranswarpMotion.Pose p = pose(clock, in, now, calm);
        if (hull == null || !p.visible() || seen <= 0.004) {
            return;
        }
        double[] o = drawn(by, p);
        double[] centre = hull.at(camera, o[0], o[1], o[2]);
        double[] hole = by.at(camera, 0, 0, la * (in ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND));
        double plane = 0;
        for (int a = 0; a < 3; a++) {
            plane += (hole[a] - centre[a]) * hull.bow()[a];
        }
        WarpHull turned = rolled(hull, p.roll());
        boolean cut = Math.abs(plane) < (hull.size()[2] / 2 + 1) * Math.max(1, p.stretch())
                || (in ? plane < 0 : plane > 0);
        if (cut) {
            WarpLight.cut(context, turned, centre, p.stretch(), plane, in ? 1 : -1);
        }
        WarpLight.hull(context, ship, turned, centre, p.stretch(), now / 1e9, new WarpLight.HullLight(seen,
                WarpLight.KEY_SPACE, WarpLight.SIDE_SPACE, RIM, new double[] {0, 0, plane + la * (in ? -0.4 : 0.3)},
                shine(clock, in, dim)), cut ? plane : Double.NaN, in ? 1 : -1);
        if (!cut && p.stretch() < 1.05) {
            WarpWindows.draw(context, Minecraft.getInstance().level, ship, seen);
        }
    }

    @Override
    public void draw(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, Long ship, WarpHull by, WarpHull hull,
            double clock, boolean in, long now, boolean calm, boolean dim) {
        solid(pose, lights, camera, by, clock, in, now, calm, dim);
        lights(lights, camera, by, hull, clock, in, now, calm);
    }

    /** The hole and the blocks, which hide what is behind them: drawn on the picture itself. */
    private static void solid(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpHull by, double clock, boolean in,
            long now, boolean calm, boolean dim) {
        double la = by.length();
        TranswarpSky.hole(pose, lights, by,
                by.at(camera, 0, 0, la * (in ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND)), la, clock,
                in, TranswarpSky.seconds(now, calm), dim ? 0.25 : 1);
    }

    /** Her engines and the light dragged out behind her. */
    private static void lights(WarpGpu.Lights lights, Vec3 camera, WarpHull by, WarpHull hull, double clock, boolean in,
            long now, boolean calm) {
        TranswarpMotion.Pose p = pose(clock, in, now, calm);
        if (hull == null || !p.visible()) {
            return;
        }
        double la = by.length();
        double[] o = drawn(by, p);
        double hole = la * (in ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND);
        double stern = o[2] - hull.size()[2] * 0.5 * p.stretch();
        if (in ? stern < hole : stern > hole) {
            MovieOutside.engines(lights, rolled(hull, p.roll()), camera, o, p.engines(), amount(clock, in), ENGINE);
        }
        double[] at = hull.at(camera, o[0], o[1], o[2]);
        if (in && p.pull() > 0.25) {
            lights.strip(hull.at(camera, o[0], o[1], o[2] - la * (1 + 2.2 * p.pull())), at, la * 0.16,
                    TranswarpSky.MAGENTA, 0, p.pull() * 0.55);
        } else if (!in && clock > 0 && clock < 1.6) {
            lights.strip(by.at(camera, 0, 0, hole), at, la * 0.2, TranswarpSky.MAGENTA, 0,
                    0.5 * Math.exp(-clock * 2.2));
        }
    }

    /** In the tunnel, from the Warp camera: the light that runs along her walls, falling on her. */
    @Override
    public void underWayPicture(WorldRenderContext context, Vec3 camera, Long ship, WarpHull rest, long now,
            double left, boolean calm) {
        TranswarpMotion.Pose p = underWay(now, calm);
        WarpMates.Placed placed = WarpMates.placed(rest, drawn(rest, p), now);
        WarpHull h = placed.hull();
        double[] o = placed.o();
        float end = (float) (2 * TranswarpMotion.endLight(left));
        WarpLight.corners(1);
        WarpLight.glow(1);
        WarpLight.hull(context, ship, rolled(h, p.roll()), h.at(camera, o[0], o[1], o[2]), p.stretch(), now / 1e9,
                WarpStorm.lit(new WarpLight.HullLight(1, KEY_TUNNEL, SIDE_TUNNEL, RIM,
                        new double[] {0, 0, h.length() * 5}, new float[] {0.9f * end, 0.5f * end, end}), h,
                        WarpStorm.shard(), now), Double.NaN, 0);
        WarpWindows.draw(context, Minecraft.getInstance().level, ship, 1);
    }

    /** In the tunnel, from the Warp camera: her engines, the wash off her sides and the glow at her prow. */
    @Override
    public void underWayLights(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, Long ship, WarpHull rest, long now,
            boolean calm) {
        TranswarpMotion.Pose p = underWay(now, calm);
        WarpMates.Placed placed = WarpMates.placed(rest, drawn(rest, p), now);
        WarpHull h = placed.hull();
        double[] o = placed.o();
        WarpHull turned = rolled(h, p.roll());
        double la = h.length();
        double half = h.size()[2] * 0.5;
        MovieOutside.engines(lights, turned, camera, o, p.engines(), 1, ENGINE);
        for (int side = -1; side <= 1; side += 2) {
            double x = o[0] + side * h.size()[0] * 0.45;
            lights.strip(turned.at(camera, x, o[1], o[2] - la * 2.4), turned.at(camera, x, o[1], o[2] - half * 0.6),
                    la * 0.03, WASH, 0, 0.7);
        }
        lights.dot(h.at(camera, o[0], o[1], o[2] + half * 1.05), la * 0.225, PROW, 1, 0.3);
        WarpStorm.sparks(lights, h, camera, o, false, WarpStorm.shard(), now);
    }

    /** Her hull's axes as she is drawn, rolled about her bow. */
    static WarpHull rolled(WarpHull h, double roll) {
        double c = Math.cos(roll);
        double s = Math.sin(roll);
        double[] right = new double[3];
        double[] up = new double[3];
        for (int a = 0; a < 3; a++) {
            right[a] = h.right()[a] * c + h.up()[a] * s;
            up[a] = h.up()[a] * c - h.right()[a] * s;
        }
        return new WarpHull(h.centre(), right, up, h.bow(), h.size());
    }
}
