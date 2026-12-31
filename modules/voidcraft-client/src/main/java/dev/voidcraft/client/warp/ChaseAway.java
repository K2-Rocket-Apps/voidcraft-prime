package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.ChaseRoad.length;
import static dev.voidcraft.client.warp.ChaseRoad.less;
import static dev.voidcraft.client.warp.ChaseRoad.plus;
import static dev.voidcraft.client.warp.ChaseRoad.unit;

import dev.voidcraft.client.warp.WarpShots.Angle;
import dev.voidcraft.client.warp.WarpShots.Shot;

/**
 * She gets away: how a chase in warp ends when she outruns those after her ({@code movie.js}: {@code awayFrom},
 * {@code shotLost}, {@code paintAway}). By the ordinary warp her bubble stretches and she is a spark; by Transwarp her
 * tunnel runs off and its end falls to blocks; by Riptide her stream pulls out and leaves drops behind. Pure; q is
 * seconds since she began to pull away, and lengths are in the chased ship's own as the chase is staged.
 */
public final class ChaseAway {

    /** When she is out of sight, and only the spark of her is left. */
    public static final double GONE = 2.5;
    /** When all of it is over. */
    public static final double LAST = 4.6;
    /** How long before that the last of it takes to go. */
    public static final double FADE = 0.6;
    /** How long she hangs before she goes. */
    private static final double PAUSE = 0.6;

    private ChaseAway() {
    }

    /** @return seconds since she really moved off, 0 before */
    public static double off(double q) {
        return Math.max(0, q - PAUSE);
    }

    /** @return how far ahead of where she was she is, her lengths */
    public static double ahead(double q) {
        double x = off(q);
        return 1.5 * x * x + 0.95 * Math.pow(x, 5);
    }

    /** @return how far those after her have fallen back from where they were, her lengths */
    public static double back(double q) {
        return 0.22 * (1 - Math.exp(-off(q) * 1.2));
    }

    /** @return how long her bubble is drawn */
    public static double stretch(double q) {
        return 1 + Math.min(5, (ahead(q + 0.05) - ahead(q)) / 0.05 * 0.12);
    }

    /** @return whether she is out of sight */
    public static boolean gone(double q) {
        return q > GONE;
    }

    /** @return how much is left of what the two did to each other: the strain on her wall, the reach of her stream */
    public static double hold(double q) {
        return 1 - WarpMotion.ease(0, 0.9, q);
    }

    /** @return how much of the whole picture is left, 1 until its last moments */
    public static double left(double q) {
        return 1 - WarpMotion.ease(LAST - FADE, LAST, q);
    }

    /** @return the brightness of the spark she goes out as */
    public static double spark(double q) {
        double k = q - GONE;
        return Math.exp(-Math.max(0, k) * 2.2) * WarpMotion.ease(-0.25, 0, k);
    }

    /** @return how taut the strings she snaps are */
    public static double taut(double q) {
        double x = off(q);
        return x < 0.5 ? WarpMotion.ease(0, 0.5, x) : Math.exp(-(x - 0.5) * 2.4) * Math.cos((x - 0.5) * 9) * 0.55;
    }

    /**
     * The Movie's camera: over the shoulder of the first of those after her, as she goes.
     *
     * @param p where the first of them is
     * @param b where she is
     * @param l the chased ship's length, as it is staged
     * @param la the longest's of those who come
     * @return the shot, in the same metres
     */
    public static Shot shot(Angle angle, double[] p, double[] b, double l, double la, double q) {
        if (angle != Angle.MOVIE) {
            return new Shot(plus(p, unit(angle.from()), la * 5), p, 0);
        }
        double[] to = less(new double[] {b[0], b[1], Math.min(b[2], l * 16)}, p);
        double far = length(to);
        double[] f = far < 1 ? new double[] {0, 0, 1} : unit(to);
        double[] s = Math.hypot(f[0], f[2]) < 1e-3 ? new double[] {1, 0, 0} : unit(new double[] {f[2], 0, -f[0]});
        double[] up = {f[1] * s[2] - f[2] * s[1], f[2] * s[0] - f[0] * s[2], f[0] * s[1] - f[1] * s[0]};
        double k = WarpMotion.ease(0, 4.4, q);
        double[] eye = plus(plus(plus(p, f, -la * (2.7 - 0.6 * k)), s, -la * (1 - 0.25 * k)), up,
                la * (1.15 - 0.3 * k));
        return new Shot(eye, plus(p, f, far * 0.55), -0.05 + 0.05 * k);
    }
}
