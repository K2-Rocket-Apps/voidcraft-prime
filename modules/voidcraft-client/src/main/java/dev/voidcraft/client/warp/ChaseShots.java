package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.ChaseRoad.END;
import static dev.voidcraft.client.warp.ChaseRoad.IN;
import static dev.voidcraft.client.warp.ChaseRoad.RIP;
import static dev.voidcraft.client.warp.ChaseRoad.TOUCH;
import static dev.voidcraft.client.warp.ChaseRoad.length;
import static dev.voidcraft.client.warp.ChaseRoad.less;
import static dev.voidcraft.client.warp.ChaseRoad.mix;
import static dev.voidcraft.client.warp.ChaseRoad.plus;
import static dev.voidcraft.client.warp.ChaseRoad.times;
import static dev.voidcraft.client.warp.ChaseRoad.unit;

import dev.voidcraft.client.warp.WarpShots.Angle;
import dev.voidcraft.client.warp.WarpShots.Shot;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.List;

/**
 * Where a chase in warp is watched from: the Movie's own cameras ({@code movie.js}: {@code shotInv}, {@code shotJoin},
 * {@code inInv}, {@code inJoin}). Pure; every place is in metres on the chased ship's axes from her middle.
 *
 * <p>The Movie runs its great moment more than once, from outside, from the chaser and from the chased. A chase is
 * flown only once, so its own angle cuts between the three as the seconds go by.
 */
public final class ChaseShots {

    /** Until when a tunnel is watched from outside it, on the Movie's clock. */
    public static final double INSIDE = 15.3;
    /** When the wall between the two tunnels begins to give. */
    private static final double CRACKING = 11.4;
    /** Until when she who comes by Transwarp is seen in her own tunnel. */
    private static final double BORED = RIP + 0.6;
    /** How long she who comes is shown her own ship at first, as in the Movie, and the least a shot after it lasts. */
    private static final double HER_OWN = 4.2;
    private static final double LEAST = 1.5;
    /** The number of the first shot when nothing in the Movie goes on from it. */
    private static final int FIRST_SHOT = 50;
    /** How far to the side of the middle a place may be and still be well in the picture, of its half width. */
    private static final double FRAMED = 0.89;
    /** However wide the picture is, no farther than in the Movie's. */
    private static final double WIDEST = Math.toRadians(33);
    /** The lens from aboard: the Movie's bridge has a wider one. */
    private static final double ABOARD = 0.47 / WarpShots.LENS;

    /** Whose eyes it is watched through. */
    public enum From { OUTSIDE, CHASER, CHASED }

    /**
     * Who watches.
     *
     * @param chaser whether the viewer is aboard one who comes
     * @param since for how long they have seen it, seconds
     */
    public record Viewer(boolean chaser, double since) {

        /** Aboard the chased ship. */
        public static final Viewer CHASED = new Viewer(false, 0);

        /** @return aboard one who comes */
        public static Viewer coming(double since) {
            return new Viewer(true, since);
        }
    }

    private record Cut(double until, From from) {
    }

    private static final Cut[] BURSTING = {new Cut(5.2, From.OUTSIDE), new Cut(8.4, From.CHASER),
        new Cut(10.7, From.CHASED), new Cut(13.3, From.OUTSIDE), new Cut(15, From.CHASER), new Cut(16.2, From.CHASED),
        new Cut(19.2, From.OUTSIDE), new Cut(21, From.CHASED), new Cut(END, From.OUTSIDE)};
    private static final Cut[] JOINING = {new Cut(4.6, From.OUTSIDE), new Cut(6.2, From.CHASED),
        new Cut(8.2, From.CHASER), new Cut(12.6, From.OUTSIDE), new Cut(14.4, From.CHASED), new Cut(20.4, From.OUTSIDE),
        new Cut(21.6, From.CHASED), new Cut(END, From.OUTSIDE)};
    /**
     * What she who comes is shown: the Movie's cuts for a chase one flies, first her own ship, then both, then in with
     * her ({@code flyNow} and {@code JC} in {@code movie.js}), each moment once. By Transwarp she is left as soon as
     * she is through: behind a big ship there is no room for the eye between her and the wall.
     */
    private static final Cut[] CHASING_BUBBLE = {new Cut(5.2, From.CHASER), new Cut(8.6, From.OUTSIDE),
        new Cut(13.2, From.CHASER), new Cut(15.4, From.OUTSIDE), new Cut(18.3, From.CHASER),
        new Cut(21.4, From.OUTSIDE), new Cut(24.6, From.CHASER), new Cut(END, From.OUTSIDE)};
    private static final Cut[] CHASING_TUNNEL = {new Cut(5.2, From.CHASER), new Cut(8.6, From.OUTSIDE),
        new Cut(11.2, From.CHASER), new Cut(13.8, From.OUTSIDE), new Cut(BORED, From.CHASER),
        new Cut(21.4, From.OUTSIDE), new Cut(24.6, From.CHASER), new Cut(END, From.OUTSIDE)};
    private static final Cut[] CHASING_STREAM = {new Cut(5.2, From.CHASER), new Cut(8.6, From.OUTSIDE),
        new Cut(14.8, From.CHASER), new Cut(19.6, From.OUTSIDE), new Cut(23.4, From.CHASER),
        new Cut(END, From.OUTSIDE)};
    private static final double[] AHEAD = {0, 0, 1};

    private ChaseShots() {
    }

    /**
     * One of those who come, as she is now.
     *
     * @param berth her berth
     * @param at her middle
     * @param tan the way she goes, unit
     * @param size her breadth, height and length
     * @param lean how far her starboard side is up, as the height of a unit vector out along it
     */
    public record Seen(int berth, double[] at, double[] tan, double[] size, double lean) {

        /** Level. */
        public Seen(int berth, double[] at, double[] tan, double[] size) {
            this(berth, at, tan, size, 0);
        }
    }

    /**
     * What there is to see.
     *
     * @param stage what the chase is staged for
     * @param ships all who come; the first is the one it is about
     * @param hole where the first comes through
     * @param rest where the first flies in the end
     * @param aspect how much wider the picture is than high
     */
    public record Scene(ChaseRoad.Stage stage, List<Seen> ships, double[] hole, double[] rest, double aspect) {

        /** In a picture sixteen by nine. */
        public Scene(ChaseRoad.Stage stage, List<Seen> ships, double[] hole, double[] rest) {
            this(stage, ships, hole, rest, 16 / 9.0);
        }

        /** @return the same in a picture of another shape */
        public Scene in(double shape) {
            return new Scene(stage, ships, hole, rest, shape);
        }

        /** How far to the side a place may be in it, radians. */
        double side() {
            return Math.min(WIDEST, FRAMED * Math.atan(WarpShots.lens(aspect) * aspect));
        }

        Seen first() {
            return ships.get(0);
        }

        double[] middle() {
            double[] sum = new double[3];
            for (Seen s : ships) {
                sum = plus(sum, s.at(), 1.0 / ships.size());
            }
            return sum;
        }
    }

    private static Cut[] cuts(Warp.Kind way, boolean chaser) {
        if (!chaser) {
            return way == Warp.Kind.NORMAL ? BURSTING : JOINING;
        }
        return switch (way) {
            case NORMAL -> CHASING_BUBBLE;
            case TRANSWARP -> CHASING_TUNNEL;
            case RIPTIDE -> CHASING_STREAM;
        };
    }

    /**
     * @param way how they fly
     * @param who who watches
     * @param t the Movie's clock
     * @return whose eyes the Movie's own angle has at that moment
     */
    public static From from(Warp.Kind way, Viewer who, double t) {
        if (who.chaser() && t < held(way, t - who.since())) {
            return From.CHASER;
        }
        return cutAt(way, who.chaser(), t).from();
    }

    private static Cut cutAt(Warp.Kind way, boolean chaser, double t) {
        Cut[] all = cuts(way, chaser);
        for (Cut c : all) {
            if (t < c.until()) {
                return c;
            }
        }
        return all[all.length - 1];
    }

    /**
     * Until when she who comes is shown her own ship at first: a chase is told late when the lane is short, and still
     * begins with her. What little would be left of a shot from outside after it is hers too.
     */
    private static double held(Warp.Kind way, double began) {
        double until = began + HER_OWN;
        Cut then = cutAt(way, true, until);
        if (then.from() == From.OUTSIDE && then.until() < END && then.until() - until < LEAST) {
            until = then.until();
        }
        return way == Warp.Kind.TRANSWARP ? Math.min(until, Math.max(began, BORED)) : until;
    }

    /**
     * @param angle the angle the viewer holds
     * @param way how they fly
     * @param who who watches
     * @param t the Movie's clock
     * @return whether it is watched from outside the tunnel, where both tunnels are seen
     */
    public static boolean outside(Angle angle, Warp.Kind way, Viewer who, double t) {
        return way == Warp.Kind.TRANSWARP && angle == Angle.MOVIE && t < INSIDE && eyes(angle, way, who, t)
                == From.OUTSIDE;
    }

    /** @return the number of the shot it is, another after every cut */
    public static int cut(Angle angle, Warp.Kind way, Viewer who, double t) {
        int shots = 0;
        if (angle == Angle.MOVIE) {
            double held = who.chaser() ? held(way, t - who.since()) : 0;
            boolean first = t < held;
            if (first && cutAt(way, true, held).from() != From.CHASER) {
                shots = FIRST_SHOT;
            } else {
                for (Cut c : cuts(way, who.chaser())) {
                    shots += (first ? held : t) >= c.until() ? 1 : 0;
                }
            }
        }
        return (shots * 2 + (outside(angle, way, who, t) ? 1 : 0)) * Angle.values().length + angle.ordinal();
    }

    /** @return whether it is watched from aboard the chased ship */
    public static boolean aboardHer(Angle angle, Warp.Kind way, Viewer who, double t) {
        return eyes(angle, way, who, t) == From.CHASED;
    }

    private static From eyes(Angle angle, Warp.Kind way, Viewer who, double t) {
        From from = angle == Angle.MOVIE ? from(way, who, t) : From.OUTSIDE;
        if (from == From.CHASED && way == Warp.Kind.TRANSWARP && t < CRACKING) {
            // Her own tunnel's wall is still whole: from her there is nothing of them to be seen.
            return From.OUTSIDE;
        }
        // Only her own crew are in the tunnel she comes by.
        return from == From.CHASER && way == Warp.Kind.TRANSWARP && !who.chaser() && t < BORED ? From.OUTSIDE : from;
    }

    /**
     * @param angle the angle the viewer holds
     * @param s what there is to see
     * @param who who watches
     * @param t the Movie's clock
     * @return the shot; null once it is over, and while her crew are in the tunnel they come by with the camera there
     */
    public static Shot shot(Angle angle, Scene s, Viewer who, double t) {
        Warp.Kind way = s.stage().way();
        if (t > END) {
            return null;
        }
        From from = eyes(angle, way, who, t);
        boolean tunnel = way == Warp.Kind.TRANSWARP;
        if (tunnel && who.chaser() && t < BORED && (angle != Angle.MOVIE || from == From.CHASER)) {
            return null;
        }
        Shot shot = switch (from) {
            case CHASER -> chaser(s, t);
            case CHASED -> chased(s, t);
            default -> outside(angle, way, who, t) ? both(s, movie(angle, s, t), t) : movie(angle, s, t);
        };
        double[] eye = shot.eye();
        for (int i = 0; i < 4; i++) {
            eye = clear(eye, new double[3], s.stage().host());
            for (Seen o : s.ships()) {
                if (!tunnel || t > RIP) {
                    eye = clear(eye, o.at(), o.size());
                }
            }
        }
        if (tunnel && !outside(angle, way, who, t)) {
            double off = Math.hypot(eye[0], eye[1]);
            double most = s.stage().round() * 0.84;
            if (off > most) {
                eye[0] *= most / off;
                eye[1] *= most / off;
            }
        }
        return new Shot(eye, shot.at(), shot.roll(), shot.zoom());
    }

    /**
     * The Movie looks at where the second tunnel will come in, and shows the tunnel itself only as it gets there; for
     * most of that time it is inside it, with her crew. Those who are not see both: from as much farther off as the
     * second one still has to come, and between the two.
     */
    private static Shot both(Scene s, Shot shot, double t) {
        double l = s.stage().length();
        double much = t < 4.6 ? 0 : ez(0, 2.4, ChaseRoad.head(t));
        double[] front = plus(s.hole(), ChaseRoad.awayFrom(s.stage().way()), ChaseRoad.head(t) * l);
        double[] c = mix(s.hole(), front, 0.5);
        double[] at = mix(shot.at(), c, much);
        double[] back = less(shot.eye(), c);
        // However big the ships are, both ends of what is going on stay in the picture: this is the least that does it.
        double least = 0.5;
        double most = 5.5;
        for (int i = 0; i < 40; i++) {
            double half = (least + most) / 2;
            if (framed(plus(c, back, half), at, s.hole(), front, s.side())) {
                most = half;
            } else {
                least = half;
            }
        }
        // The greater of the two, going over from one to the other without a jerk.
        double wish = 1 + 0.45 * much;
        double far = (wish + most + Math.sqrt((wish - most) * (wish - most) + 0.02 * much)) / 2;
        return new Shot(plus(c, back, far), at, shot.roll(), shot.zoom());
    }

    private static boolean framed(double[] eye, double[] at, double[] one, double[] other, double side) {
        return off(eye, at, one) <= side && off(eye, at, other) <= side;
    }

    /** How far from the middle of the picture a place is, radians. */
    private static double off(double[] eye, double[] at, double[] place) {
        double[] a = unit(less(at, eye));
        double[] b = unit(less(place, eye));
        return Math.acos(Math.max(-1, Math.min(1, a[0] * b[0] + a[1] * b[1] + a[2] * b[2])));
    }

    /** The Movie's camera from outside. */
    static Shot movie(Angle angle, Scene s, double at) {
        double t = Math.max(0, at);
        return s.stage().way() == Warp.Kind.NORMAL ? bursting(angle, s, t) : joining(angle, s, t);
    }

    private static Shot bursting(Angle angle, Scene s, double t) {
        double[] radii = s.stage().radii();
        double m = Math.max(radii[0], Math.max(radii[1], radii[2]));
        double la = s.stage().longest();
        double l = s.stage().length();
        int n = s.stage().together();
        double wide = n > 3 ? 1.55 : n > 1 ? 1.4 : 1;
        double[] p = s.first().at();
        double[] tan = s.first().tan();
        double[] e = s.hole();
        double[] f = s.rest();
        if (angle != Angle.MOVIE) {
            double far = length(p);
            double[] c = times(p, 0.5 * Math.min(1, m * 3.4 / Math.max(1, far)));
            return new Shot(plus(c, unit(angle.from()), Math.max(m * 2.1, Math.min(far * 0.62, m * 3.4) + la)), c, 0);
        }
        if (n > 1 && t >= RIP && t < IN + 0.2) {
            double k = ez(RIP, IN + 0.2, t);
            double a = lerp(1.75, 2.05, k);
            return new Shot(new double[] {Math.sin(a) * m * lerp(1.75, 1.95, k), m * lerp(0.75, 0.95, k),
                Math.cos(a) * m * 1.9}, new double[] {m * 0.1, 0, -m * 0.18}, 0.03);
        }
        if (t < 5.2) {
            double k = t / 5.2;
            return new Shot(new double[] {lerp(-1.02, -0.86, k) * m * 1.2, lerp(0.12, 0.3, k) * m,
                lerp(1.5, 1.24, k) * m}, mix(new double[] {0, 0, -m * 0.1}, new double[] {m * 0.1, -m * 0.04, -m * 0.8},
                    k * 0.6), 0.05);
        }
        if (t < 8.6 && n > 1) {
            double k = (t - 5.2) / 3.4;
            double[] c = s.middle();
            return new Shot(add(plus(c, tan, -la * (6.8 - 1.2 * k)), la * (0.4 - 0.4 * k), la * (1.7 - 0.3 * k), 0),
                    plus(c, tan, l * 1.3), -0.05 + 0.04 * k, 1.04);
        }
        if (t < 8.6) {
            double k = (t - 5.2) / 3.4;
            return new Shot(add(plus(p, tan, -la * (2.05 - 0.5 * k)), la * (0.95 - 0.5 * k), la * (0.62 - 0.12 * k), 0),
                    plus(p, tan, l * 2.2), -0.06 + 0.04 * k, 1.05);
        }
        if (t < 13.4) {
            double k = (t - 8.6) / 4.8;
            double[] c = mix(p, new double[3], (n > 1 ? 0.43 : 0.5) + 0.12 * k);
            return new Shot(plus(c, unit(new double[] {1.05, 0.42, 0.18 - 0.5 * k}), lerp(3.3, 2.05, ez(0, 1, k)) * m
                    * (n > 1 ? 1.14 : 1)), c, 0.06 - 0.05 * k);
        }
        if (t < RIP) {
            double k = (t - 13.4) / 3.6;
            double[] out = unit(add(ChaseBerths.toward(s.first().berth()), 0.75, 0.15, 0.35));
            return new Shot(add(plus(e, out, la * lerp(2.1, 1.65, k) * wide), 0, la * 0.1, -la * 0.25),
                    add(mix(e, p, 0.35), 0, 0, la * 0.12), -0.08 + 0.06 * k, lerp(1.05, 0.9, k));
        }
        if (t < IN + 0.2) {
            double k = ez(RIP, IN + 0.2, t);
            return new Shot(plus(mix(e, f, k * 0.75), unit(new double[] {1.25, 0.55, -0.35 + 0.25 * k}),
                    lerp(2.5, 3.1, k) * la + l * 0.35 * k), mix(e, mix(f, new double[3], 0.3), k), 0.05 - 0.09 * k);
        }
        double k = (t - IN - 0.2) / (END - IN - 0.2);
        double a = lerp(2.45, 1.05, k);
        double r = lerp(1.18, 1.42, k) * m;
        double[] c = mix(f, new double[3], 0.62);
        return new Shot(add(c, Math.sin(a) * r, lerp(0.42, 0.2, k) * r, Math.cos(a) * r), c, -0.04 + 0.08 * k,
                0.95);
    }

    private static Shot joining(Angle angle, Scene s, double t) {
        boolean tunnel = s.stage().way() == Warp.Kind.TRANSWARP;
        double turn = ChaseBerths.round(s.stage().way(), s.first().berth());
        double hx = Math.cos(turn);
        double hy = Math.sin(turn);
        double rw = s.stage().round();
        double re = s.stage().between();
        double rh = s.stage().longest() * 0.95;
        double la = s.stage().longest();
        double l = s.stage().length();
        double s2 = s.stage().host()[2];
        double[] hole = s.hole();
        double[] mid = s.middle();
        if (angle != Angle.MOVIE) {
            double[] d = unit(angle.from());
            if (tunnel) {
                double[] e = times(d, rw * 2.3 + s2 * 0.4);
                double y = Math.hypot(e[0], e[1]);
                double k = y > re ? re / y : 1;
                boolean across = angle == Angle.SIDE || angle == Angle.ABOVE;
                return new Shot(new double[] {e[0] * k, e[1] * k, across ? rw * 0.5 : e[2]}, times(hole,
                        angle == Angle.FRONT ? 0.45 : angle == Angle.BEHIND ? 0.2 : 0.55), 0, 1.2);
            }
            double[] c = {0, 0, hole[2] * 0.4};
            return new Shot(plus(c, d, Math.max(rw * 2.7, s2 * 0.95) + la), c, 0);
        }
        if (tunnel && t < INSIDE) {
            if (t < 4.6) {
                double k = t / 4.6;
                return new Shot(at(hx, hy, -rw * 1.7, rw * lerp(1.5, 1.1, k), rw * lerp(3.6, 2.7, k) + s2 * 0.55),
                        new double[] {0, 0, -rw * 0.2}, 0.06);
            }
            if (t < 10.2) {
                double k = (t - 4.6) / 5.6;
                return new Shot(plus(hole, at(hx, hy, rw * lerp(1.2, 1, k), rw * lerp(1.9, 1.5, k),
                        -l * lerp(5.2, 3.2, k)), 1), plus(hole, at(hx, hy, -rw * 0.5, 0, rw * 0.4), 1), -0.05);
            }
            double k = (t - 10.2) / 5.1;
            double[] away = unit(new double[] {hx * 0.52, hy * 0.52, -0.85});
            return new Shot(plus(hole, at(hx, hy, rw * lerp(1.5, 1.1, k), rw * lerp(2.7, 2.1, k),
                    rw * lerp(0.2, 0.9, k)), 1), plus(hole, away, rh * lerp(1.4, 0.3, k)), 0.08 - 0.1 * k);
        }
        if (tunnel) {
            if (t < IN) {
                double k = ez(INSIDE, IN, t);
                return new Shot(at(hx, hy, -re * 0.9, re * lerp(-0.1, 0.35, k), rw * lerp(0.75, 1.5, k) + s2 * 0.2 * k),
                        mix(times(hole, 0.9), mid, ez(RIP + 0.6, IN, t) * 0.55), -0.08 + 0.05 * k, 1.22);
            }
            double k = (t - IN) / (END - IN);
            double a = lerp(3.3, 5.3, k);
            return new Shot(new double[] {Math.cos(a) * re, Math.sin(a) * re * 0.9,
                lerp(rw * 1.5 + s2 * 0.2, rw * 1.9 + s2 * 0.4, k)}, times(mid, 0.5), 0.04, 1.2);
        }
        // Light hides nothing: by Riptide it is seen from outside all the way.
        if (t < 5) {
            double k = t / 5;
            return new Shot(at(hx, hy, -rw * 1.2, rw * 1.4, rw * lerp(3.3, 2.5, k) + s2 * 0.5),
                    new double[] {0, 0, -rw * 0.3}, 0.05);
        }
        if (t < 9.6) {
            double k = (t - 5) / 4.6;
            return new Shot(add(plus(mid, new double[] {hx, hy, 0}, la * 1.2), 0, la * 1.4,
                    -la * lerp(5.5, 4.4, k) - rw * 0.5), plus(mix(mid, new double[3], 0.45), AHEAD, l * 0.8), -0.05,
                        1.02);
        }
        if (t < 16.4) {
            double k = (t - 9.6) / 6.8;
            return new Shot(plus(hole, at(hx, hy, la * lerp(1.7, 1.1, k), la * lerp(-3.6, -2.6, k) - rw * 0.3,
                    la * lerp(2.2, 1.2, k) + rw * 0.25), 1), mix(mix(hole, s.first().at(), 0.5),
                        new double[] {0, 0, hole[2]}, 0.22), 0.1);
        }
        double k = Math.max(0, Math.min(1, (t - 16.4) / (END - 16.4)));
        double a = lerp(0.2, 2.3, k);
        double y = rw * lerp(1.9, 2.3, k) + la * 0.8;
        return new Shot(plus(at(hx, hy, Math.cos(a + 3.6) * y, Math.sin(a + 3.6) * y * 0.75, rw * lerp(1.5, 1.9, k)
                + s2 * 0.3), AHEAD, -rw * 0.2), times(mid, 0.45), -0.05 + 0.08 * k);
    }

    /** From her who comes: the Movie's bridge has no hull round it, so she is watched from just over her. */
    private static Shot chaser(Scene s, double t) {
        boolean burst = s.stage().way() == Warp.Kind.NORMAL;
        Seen o = s.first();
        double la = s.stage().longest();
        double s2 = s.stage().host()[2];
        boolean many = s.stage().together() > 1;
        double[] to = burst ? new double[] {0, 0, s2 * ez(RIP, IN, t) * 0.1} : new double[] {0, 0, s2 * 0.1};
        double k = burst ? lerp(0.8, 0.93, ez(RIP, IN, t)) : lerp(0.35, 0.86, ez(RIP, IN + 1, t));
        double[] f = unit(mix(o.tan(), unit(less(to, o.at())), k));
        double back = burst ? lerp(many ? 1.25 : 0.5, many ? 0.35 : 0.05, ez(RIP + 0.6, IN, t))
                : lerp(many ? 1.1 : 0.5, many ? 0.35 : 0.05, ez(RIP + 1, IN + 1, t));
        // It leans with her, by a little more than half.
        double roll = Math.asin(Math.max(-1, Math.min(1, o.lean()))) * 0.6;
        double[] up = ChaseRoad.frame(f, roll)[1];
        double[] eye = plus(plus(o.at(), f, -la * back), up, o.size()[1] * 0.5 + la * 0.12);
        return new Shot(eye, plus(eye, unit(plus(f, up, -0.07)), Math.max(la, length(less(eye, to)))), roll, ABOARD);
    }

    /** From the chased ship, out of the side they come on. */
    private static Shot chased(Scene s, double t) {
        double[] size = s.stage().host();
        double[] p = s.first().at();
        double[] eye;
        double[] first;
        double k;
        if (s.stage().way() == Warp.Kind.NORMAL) {
            double[] g = unit(new double[] {0.66, 0.14, -0.75});
            double[] there = new double[] {p[0], 0, p[2] * size[0] / size[2]};
            double[] before = times(unit(new double[] {g[0], 0, g[2]}), size[0] * 0.46);
            eye = add(mix(before, times(unit(there), size[0] * 0.46), ez(TOUCH + 1, IN, t)), 0, size[1] * 0.22, 0);
            first = g;
            k = ez(TOUCH - 6, IN - 1, t) * 0.94;
        } else {
            boolean tunnel = s.stage().way() == Warp.Kind.TRANSWARP;
            double hx = Math.cos(ChaseBerths.round(s.stage().way(), s.first().berth()));
            eye = new double[] {hx * size[0] * 0.46, size[1] * 0.3 + 1, -size[2] * 0.22};
            first = unit(less(s.hole(), eye));
            k = (tunnel ? ez(RIP + 0.4, RIP + 1.8, t) : ez(TOUCH - 7, TOUCH - 3, t)) * 0.94;
        }
        double[] to = unit(less(p, eye));
        if (s.stage().way() != Warp.Kind.TRANSWARP) {
            k = seen(first, to, k, 0.92 * Math.atan(0.47 * s.aspect()));
        }
        double[] f = unit(mix(first, to, k));
        double[] up = ChaseRoad.frame(f, 0)[1];
        return new Shot(eye, plus(eye, unit(plus(f, up, -0.07)), Math.max(size[2], length(less(p, eye)))), 0, ABOARD);
    }

    /**
     * The Movie looks at where they will come in, with them at the edge of the picture. The bigger the chased ship the
     * farther apart those are: then it is turned to them as much as keeps them in it, and no more.
     */
    private static double seen(double[] first, double[] to, double k, double side) {
        double[] here = new double[3];
        if (off(here, mix(first, to, k), to) <= side) {
            return k;
        }
        double least = k;
        double most = 1;
        for (int i = 0; i < 30; i++) {
            double half = (least + most) / 2;
            if (off(here, mix(first, to, half), to) <= side) {
                most = half;
            } else {
                least = half;
            }
        }
        return most;
    }

    /** The Movie's {@code pt}: out along the side they come on, across it, and ahead. */
    private static double[] at(double hx, double hy, double out, double across, double ahead) {
        return new double[] {hx * out - hy * across, hy * out + hx * across, ahead};
    }

    /**
     * The eye, moved out of a hull and a little off it, up or down or to the side, whichever is nearest. It is moved
     * without a jump: where the two ways are nearly as near it goes out by both, and coming in over her bow or stern
     * it is moved out only as it comes, so that it is never in her and never leaps aside.
     */
    static double[] clear(double[] eye, double[] at, double[] size) {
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
        double x = out[0] <= out[1] ? 1 : ez(0.5, 1, out[1] / out[0]) * middle(eye, at, out, 0);
        double y = out[1] <= out[0] ? 1 : ez(0.5, 1, out[0] / out[1]) * middle(eye, at, out, 1);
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
        return ez(0, 0.25, Math.abs(eye[a] - at[a]) / reach);
    }

    private static double ez(double a, double b, double v) {
        return WarpMotion.ease(a, b, v);
    }

    private static double lerp(double a, double b, double k) {
        return a + (b - a) * k;
    }

    private static double[] add(double[] p, double x, double y, double z) {
        return new double[] {p[0] + x, p[1] + y, p[2] + z};
    }
}
