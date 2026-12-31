package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import java.util.function.DoubleFunction;
import org.junit.jupiter.api.Test;

/**
 * Every Movie shot, eye scaled by {@link WarpCamera#closer} as WarpCamera.pose does for the MOVIE angle, for a ship of
 * 523 (bow) x 156 (up) x 266 (across): the eye must stay outside her box, with the 4 m near plane to spare, measured
 * at her rest place and, where a shot follows her drift, at the place it follows. Also held FRONT and BEHIND, and a
 * held angle on a warp with no hole.
 */
class WarpMovieShotClearanceTest {

    private static final double LA = 523;
    private static final double[] HALF = {133, 78, 261.5};
    private static final double MARGIN = 4;

    /** Signed distance from a point to the box about {@code centre}: negative inside. */
    private static double outside(double[] p, double[] centre) {
        double d = Double.NEGATIVE_INFINITY;
        double out = 0;
        for (int a = 0; a < 3; a++) {
            double e = Math.abs(p[a] - centre[a]) - HALF[a];
            d = Math.max(d, e);
            out += Math.max(e, 0) * Math.max(e, 0);
        }
        return d > 0 ? Math.sqrt(out) : d;
    }

    private static double[] scaled(WarpShots.Shot shot) {
        double c = WarpCamera.closer(LA);
        return new double[] {shot.eye()[0] * c, shot.eye()[1] * c, shot.eye()[2] * c};
    }

    private record Worst(double clearance, double at) {
    }

    private static Worst sweep(double from, double to, DoubleFunction<WarpShots.Shot> shot,
            DoubleFunction<double[]> centre) {
        double worst = Double.POSITIVE_INFINITY;
        double where = from;
        for (double t = from; t <= to; t += 0.01) {
            WarpShots.Shot s = shot.apply(t);
            if (s == null) {
                continue;
            }
            double c = outside(scaled(s), centre.apply(t));
            if (c < worst) {
                worst = c;
                where = t;
            }
        }
        return new Worst(worst, where);
    }

    private static void check(String name, Worst worst) {
        System.out.printf("SHOT %-22s nearest %7.1f m outside her box (t=%.2f)%n", name, worst.clearance(),
                worst.at());
        assertTrue(worst.clearance() > MARGIN, name + ": the eye is " + worst.clearance() + " m from her at "
                + worst.at());
    }

    private static final DoubleFunction<double[]> REST = t -> new double[3];

    @Test
    void theMoviesShotsKeepOutOfHer() {
        check("charging", sweep(0, 30, t -> WarpShots.charging(t, LA), REST));
        check("leaving", sweep(-6, 4, k -> WarpShots.leaving(k, LA), REST));
        check("arriving", sweep(0, 9, q -> WarpShots.arriving(q, LA), REST));
        check("transwarpLeaving", sweep(-6, 4, k -> WarpShots.transwarpLeaving(k, LA), REST));
        check("transwarpArriving", sweep(0, 9, q -> WarpShots.transwarpArriving(q, LA), REST));
        check("riptideLeaving", sweep(-8, 4, k -> WarpShots.riptideLeaving(k, LA), REST));
        check("riptideArriving", sweep(0, 9, q -> WarpShots.riptideArriving(q, LA), REST));
        check("underWay", sweep(0, 31, g -> WarpShots.underWay(g, 31 - g, WarpMotion.sway(g, true), LA),
                g -> {
                    double[] s = WarpMotion.sway(g, true);
                    return new double[] {s[0] * LA, s[1] * LA, s[2] * LA};
                }));
        check("tunnel", sweep(0, 31, g -> WarpShots.tunnel(g, 31 - g, TranswarpMotion.underWay(g, 1, false), LA),
                g -> {
                    TranswarpMotion.Pose p = TranswarpMotion.underWay(g, 1, false);
                    return new double[] {p.right() * LA, p.up() * LA, p.along() * LA};
                }));
        for (double stream : new double[] {0, 1}) {
            check("stream " + stream, sweep(0, 40, g -> WarpShots.stream(g, 40 - g,
                    RiptideMotion.underWay(g, g, stream, 1, false), LA), g -> {
                        RiptideMotion.Pose p = RiptideMotion.underWay(g, g, stream, 1, false);
                        return new double[] {p.right() * LA, p.up() * LA, p.along() * LA};
                    }));
        }
    }

    @Test
    void heldAnglesKeepOutOfHer() {
        for (WarpShots.Angle angle : WarpShots.Angle.values()) {
            if (angle == WarpShots.Angle.MOVIE) {
                continue;
            }
            for (double through : new double[] {0, TranswarpMotion.HOLE_AHEAD, TranswarpMotion.HOLE_BEHIND,
                RiptideMotion.WATER_AHEAD, RiptideMotion.WATER_BEHIND}) {
                double worst = Double.POSITIVE_INFINITY;
                for (double k = -6; k <= 3; k += 0.05) {
                    WarpShots.Shot s = WarpCamera.held(angle, WarpShots.Flock.alone(LA), through, k, Double.NaN);
                    worst = Math.min(worst, outside(s.eye(), new double[] {0, 0, s.at()[2]}));
                    worst = Math.min(worst, outside(s.eye(), new double[3]));
                }
                System.out.printf("HELD %-6s through %5.2f: nearest %7.1f m%n", angle, through, worst);
                assertTrue(worst > MARGIN, angle + " through " + through);
            }
        }
    }

    /** A held angle with no hole (an ordinary warp) is the plain angle, nearer: it still looks at her middle. */
    @Test
    void aHeldAngleOnAWarpLooksAtHer() {
        for (WarpShots.Angle angle : WarpShots.Angle.values()) {
            if (angle == WarpShots.Angle.MOVIE) {
                continue;
            }
            WarpShots.Shot plain = WarpShots.held(angle, LA);
            WarpShots.Shot shot = WarpCamera.held(angle, WarpShots.Flock.alone(LA), 0, -1, Double.NaN);
            for (int a = 0; a < 3; a++) {
                assertTrue(Math.abs(shot.eye()[a] - 0.62 * plain.eye()[a]) < 1e-6, angle + " axis " + a);
                assertTrue(Math.abs(shot.at()[a]) < 1e-9, angle + " looks at her middle");
            }
        }
    }
}
