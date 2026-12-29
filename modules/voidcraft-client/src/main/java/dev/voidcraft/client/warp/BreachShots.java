package dev.voidcraft.client.warp;

import dev.voidcraft.client.warp.WarpShots.Angle;
import dev.voidcraft.client.warp.WarpShots.Shot;
import dev.voidcraft.model.warp.Warp;

/**
 * Where the Warp camera stands while a ship breaks into another's warp ({@code movie.js}, {@code shotInv} and
 * {@code shotJoin}): from her who breaks in, from the one she breaks in on, and from outside both; the Movie's own
 * angle cuts between the three. Every place is on the viewer's own ship's axes from her middle, as {@link WarpShots}
 * has them.
 */
public final class BreachShots {

    /** When the Movie cuts: to the close one, to the tear from outside, to the wide one. */
    private static final double CLOSE = -3.1;
    private static final double TEAR = -0.45;
    private static final double WIDE = 2.0;
    /** When the camera goes back to what it does in any warp. */
    public static final double OVER = 7.5;

    private BreachShots() {
    }

    /** The three places it is watched from. */
    public enum From { CHASER, TARGET, OUTSIDE, WIDE }

    /**
     * What is in the picture, on the viewer's own axes from her middle.
     *
     * @param scene the sizes
     * @param chaser whether the viewer's own ship is the one breaking in
     * @param host the middle of the ship she breaks in on
     * @param guest the middle of her who breaks in
     * @param hole where she comes through
     * @param middle the middle of the tunnel or the stream
     */
    public record Stage(BreachPlace.Scene scene, boolean chaser, double[] host, double[] guest, double[] hole,
            double[] middle) {
    }

    /**
     * @param angle the angle the viewer holds
     * @param chaser whether their own ship is the one breaking in
     * @param q seconds from the tear
     * @return where it is watched from
     */
    public static From from(Angle angle, boolean chaser, double q) {
        return switch (angle) {
            case MOVIE -> q < CLOSE ? From.OUTSIDE : q < TEAR ? chaser ? From.CHASER : From.TARGET
                    : q < WIDE ? From.OUTSIDE : From.WIDE;
            case BEHIND -> From.CHASER;
            case FRONT -> From.TARGET;
            case SIDE -> From.OUTSIDE;
            case ABOVE -> From.WIDE;
        };
    }

    /**
     * @param angle the angle the viewer holds
     * @param s what is in the picture
     * @param q seconds from the tear
     * @return the shot, or null while there is nothing of it to see: until she is through a tunnel's wall, her own crew
     *     are in their own tunnel
     */
    public static Shot shot(Angle angle, Stage s, double q) {
        boolean tunnel = s.scene().way() == Warp.Kind.TRANSWARP;
        if (q < BreachFilm.FIRST || q > OVER || tunnel && s.chaser() && q < 0) {
            return null;
        }
        double lg = s.scene().guestLength();
        double lh = s.scene().hostLength();
        double[] n = BreachPlace.out(s.scene());
        double[] in = BreachPlace.in(s.scene());
        double[] eye;
        double[] at;
        switch (from(angle, s.chaser(), q)) {
            case CHASER -> {
                double set = WarpMotion.ease(0.9, 4, q);
                double[] back = {-in[0] * (1 - set), -in[1] * (1 - set), -in[2] * (1 - set) - set};
                eye = plus(s.guest(), back, lg * 1.35);
                eye[1] += lg * 0.34;
                at = mix(s.hole(), plus(s.host(), new double[] {0, 0, 1}, lh * 0.5), WarpMotion.ease(0, 2.2, q));
                if (tunnel && q < 0) {
                    // Outside the wall there is only the dark: from inside it until she is through.
                    return shot(Angle.FRONT, s, q);
                }
            }
            case TARGET -> {
                double across = Math.hypot(n[0], n[1]) < 1e-6 ? 1 : Math.hypot(n[0], n[1]);
                eye = s.host().clone();
                eye[0] -= n[0] / across * lh * 0.42;
                eye[1] += s.scene().host()[1] * 0.5 + lh * 0.24;
                eye[2] += (n[2] < -0.3 ? 0.62 : -0.62) * lh;
                at = mix(s.hole(), s.guest(), WarpMotion.ease(0.4, 2.8, q));
            }
            case OUTSIDE -> {
                double far = Math.max(lg, lh * 0.55);
                if (s.scene().way() == Warp.Kind.NORMAL) {
                    eye = plus(s.hole(), n, far * 1.05);
                    eye[0] += far * 0.78;
                    eye[1] += far * (n[1] < -0.3 ? -0.3 : 0.52);
                    eye[2] += far * (-1.15 + 0.5 * WarpMotion.ease(-5, 4, q));
                } else {
                    // Across the tunnel from where she comes through, or up over the stream.
                    // Where she comes in from abeam the stream is watched from its other shoulder, out of her way.
                    boolean abeam = !tunnel && Math.abs(n[0]) > Math.abs(n[1]);
                    double side = tunnel ? -0.62 * s.scene().round() : s.scene().round() * 1.35;
                    eye = plus(s.middle(), abeam ? new double[] {-n[1], n[0], 0} : n, side);
                    eye[0] += tunnel ? 0 : lh * (abeam ? -0.9 : 0.9);
                    eye[1] += lh * (tunnel ? 0.1 : 0.55);
                    eye[2] += s.hole()[2] - s.middle()[2] - lh * (1.7 - 0.4 * WarpMotion.ease(-4, 5, q));
                }
                at = mix(s.hole(), mix(s.host(), s.guest(), 0.5), 0.35 + 0.3 * WarpMotion.ease(0, 3, q));
            }
            default -> {
                double[] mid = mix(s.host(), s.guest(), 0.5);
                double span = distance(s.host(), s.guest()) + (lh + lg) * 0.5;
                double turn = 0.75 + 0.07 * q;
                double far = Math.max(span * 1.12, Math.max(lh, lg) * 1.7);
                eye = new double[] {mid[0] + Math.sin(turn) * far, mid[1] + far * 0.36,
                    mid[2] - Math.cos(turn) * far};
                at = mid;
            }
        }
        // Never in a hull: a big one that comes in close leaves little room beside a small one.
        for (int i = 0; i < 4; i++) {
            eye = clear(clear(eye, s.host(), s.scene().host()), s.guest(), s.scene().guest());
        }
        if (tunnel) {
            // Never through the wall.
            double x = eye[0] - s.middle()[0];
            double y = eye[1] - s.middle()[1];
            double off = Math.hypot(x, y);
            double most = s.scene().round() * 0.82;
            if (off > most) {
                eye[0] = s.middle()[0] + x * most / off;
                eye[1] = s.middle()[1] + y * most / off;
            }
        }
        return new Shot(eye, at, 0);
    }

    /**
     * The eye, moved out of a hull and a little off it, up or down or to the side, whichever is nearest. It is moved
     * without a jump: where the two ways are nearly as near it goes out by both, and coming in over her bow or stern
     * it is moved out only as it comes, so that it is never in her and never leaps aside.
     */
    private static double[] clear(double[] eye, double[] at, double[] size) {
        double room = 3 + 0.08 * WarpMotion.shipLength(size[0], size[1], size[2]);
        double[] out = new double[3];
        for (int a = 0; a < 3; a++) {
            out[a] = size[a] / 2 + room - Math.abs(eye[a] - at[a]);
            if (out[a] <= 0) {
                return eye;
            }
        }
        // 1 on the nearer way out; on the other, from nothing while it is twice as far to all of it as near, and
        // nothing where it would turn about at her middle. Only an eye on her very axis still goes out at once.
        double x = out[0] <= out[1] ? 1 : WarpMotion.ease(0.5, 1, out[1] / out[0]) * middle(eye, at, out, 0);
        double y = out[1] <= out[0] ? 1 : WarpMotion.ease(0.5, 1, out[0] / out[1]) * middle(eye, at, out, 1);
        // Past her bow or stern she is not there yet: room / 2 in from the end of the room, all of the way out.
        double come = Math.min(1, out[2] / (room / 2));
        double[] moved = eye.clone();
        moved[0] += (eye[0] < at[0] ? -out[0] : out[0]) * x * come;
        moved[1] += (eye[1] < at[1] ? -out[1] : out[1]) * y * come;
        return moved;
    }

    /** @return 0 on her middle across {@code a}, 1 a quarter of the way out from it */
    private static double middle(double[] eye, double[] at, double[] out, int a) {
        double reach = Math.abs(eye[a] - at[a]) + out[a];
        return WarpMotion.ease(0, 0.25, Math.abs(eye[a] - at[a]) / reach);
    }

    private static double distance(double[] a, double[] b) {
        double x = a[0] - b[0];
        double y = a[1] - b[1];
        double z = a[2] - b[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static double[] plus(double[] p, double[] v, double by) {
        return new double[] {p[0] + v[0] * by, p[1] + v[1] * by, p[2] + v[2] * by};
    }

    private static double[] mix(double[] a, double[] b, double k) {
        return new double[] {a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k};
    }
}
