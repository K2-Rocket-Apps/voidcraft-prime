package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.Arrays;

/**
 * The way one ship comes up on another in warp, breaks in and settles beside her: the Movie's own curves and clock
 * ({@code movie.js}: {@code stageInv}, {@code stageJoin}, {@code sKey}, {@code jKey}, {@code flyer}, {@code joiner}).
 * Pure. The clock {@code t} is the Movie's: from 0, when she is seen far astern, by the tear at {@link #tear}; it goes
 * on before 0. Places are in metres on the chased ship's axes from her middle: across, up, toward her bow.
 */
public final class ChaseRoad {

    /** When they touch, when the first tears in, when she is in, and when it is over, seconds. */
    public static final double TOUCH = 13;
    public static final double RIP = 17;
    public static final double IN = 20.4;
    public static final double END = 29;

    private static final int FAR = 160;
    private static final int NEAR = 50;
    private static final double[] AHEAD = {0, 0, 1};

    /**
     * What a chase is staged for: all who come share it.
     *
     * @param way how they fly
     * @param host the chased ship's breadth, height and length, metres
     * @param longest the longest of those who come ({@link ChaseBerths#length})
     * @param together how many come
     * @param room how much wider all of it is for those who came before ({@link ChaseWall#room}), 1 when nobody did
     */
    public record Stage(Warp.Kind way, double[] host, double longest, int together, double room) {

        /** With nobody in it yet, as the Movie has it. */
        public Stage(Warp.Kind way, double[] host, double longest, int together) {
            this(way, host, longest, together, 1);
        }

        /** @return the chased ship's length, as it is staged */
        public double length() {
            return ChaseBerths.stage(host, longest);
        }

        /** @return the bubble's radii */
        public double[] radii() {
            return times(ChaseBerths.bubble(host, longest, together), room);
        }

        /** @return the radius of the tunnel or the stream */
        public double round() {
            return ChaseBerths.round(host, longest, together) * room;
        }

        /**
         * @param berth a ship's berth
         * @param size her breadth, height and length
         * @return where she comes through: in the wall as it is drawn
         */
        public double[] hole(int berth, double[] size) {
            return times(ChaseBerths.hole(way, berth, host, longest, together, size), room);
        }

        /** @return half way between the chased ship's side and the tunnel's wall */
        double between() {
            return (Math.max(host[0], host[1]) / 2 + round()) / 2;
        }
    }

    /**
     * One of those who come.
     *
     * @param berth where she comes in and flies, 0 to 4
     * @param order her turn, 0 to 4
     * @param size her breadth, height and length, metres
     * @param rest where she flies in the end
     */
    public record Ship(int berth, int order, double[] size, double[] rest) {
    }

    /**
     * How she is at one moment.
     *
     * @param at her middle
     * @param tan the way she goes, unit
     * @param axes her right, up and bow, unit
     * @param strain how hard she drives at what is before her, 0 to 1
     * @param stretch how long she is drawn
     * @param glow how bright her engines are, 1 at rest
     */
    public record Pose(double[] at, double[] tan, double[][] axes, double strain, double stretch, double glow) {
    }

    private final Stage stage;
    private final Ship ship;
    private final double delay;
    private final double[] hole;
    private final double[][] way = new double[FAR + NEAR + 1][];
    private final double[] run = new double[FAR + NEAR + 1];
    private final double[][] keys;

    /** Lays the way out. */
    public ChaseRoad(Stage stage, Ship ship) {
        this.stage = stage;
        this.ship = ship;
        delay = ChaseBerths.delay(stage.way(), ship.order());
        hole = stage.hole(ship.berth(), ship.size());
        double la = stage.longest();
        double l = stage.length();
        double[] in;
        double slow;
        switch (stage.way()) {
            case NORMAL -> {
                double[] h = ChaseBerths.toward(ship.berth());
                double[] first = ChaseBerths.toward(0);
                double[] d = unit(plus(unit(less(ship.rest(), hole)), h, -0.7));
                boolean lead = ship.berth() == 0;
                double aside = la * 1.75;
                double[] from = {-l * 0.7 + (h[0] - first[0]) * aside, -l * 0.8 + (h[1] - first[1]) * aside, -l * 11};
                curve(0, FAR, from, plus(from, AHEAD, l * 6), plus(hole, d, -l * (lead ? 2.6 : 1.9)), hole);
                in = plus(hole, d, la * (lead ? 0.9 : 0.7));
                slow = 0.6;
            }
            case TRANSWARP -> {
                double[] away = away();
                for (int i = 0; i <= FAR; i++) {
                    way[i] = plus(hole, away, l * 12 * (1 - i / (double) FAR));
                }
                in = plus(hole, away, -la * 1.5);
                slow = 1.1;
            }
            default -> {
                double a = ChaseBerths.round(stage.way(), ship.berth());
                double off = Math.hypot(hole[0], hole[1]) + la * 2.6;
                double[] from = {Math.cos(a) * off, Math.sin(a) * off, hole[2] - l * 9};
                curve(0, FAR, from, plus(from, AHEAD, l * 5), plus(hole, AHEAD, -l * 1.8), hole);
                in = plus(hole, AHEAD, la * 0.7);
                slow = 1.1;
            }
        }
        curve(FAR, NEAR, hole, in, plus(ship.rest(), AHEAD, -la * slow), ship.rest());
        for (int i = 1; i < way.length; i++) {
            run[i] = run[i - 1] + length(less(way[i], way[i - 1]));
        }
        keys = keys();
    }

    private void curve(int from, int many, double[] a, double[] b, double[] c, double[] e) {
        for (int i = 0; i <= many; i++) {
            double u = i / (double) many;
            double v = 1 - u;
            double[] p = new double[3];
            for (int k = 0; k < 3; k++) {
                p[k] = v * v * v * a[k] + 3 * v * v * u * b[k] + 3 * v * u * u * c[k] + u * u * u * e[k];
            }
            way[from + i] = p;
        }
    }

    /** How far along it she is, and when: from where she comes through, metres. */
    private double[][] keys() {
        double la = stage.longest();
        double l = stage.length();
        double p = ship.size()[2] * 0.5;
        double d = delay;
        double end = run[FAR + NEAR] - run[FAR];
        double a = la * 0.4;
        return switch (stage.way()) {
            case NORMAL -> ship.berth() == 0 && ship.order() == 0
                    ? new double[][] {{0, -l * 8.6}, {4, -l * 6.3}, {8, -l * 3.7}, {11, -l * 1.75}, {TOUCH, -p - 6},
                        {15, -p - 1}, {RIP + 0.25, -p + 6}, {RIP + 1.15, a}, {RIP + 2.1, a * 2.5}, {IN + 0.6, end}}
                    : new double[][] {{0, -l * 8.6}, {4, -l * 6.3}, {8, -l * 3.7}, {11, -l * 1.75},
                        {TOUCH + d * 0.5, -p - 6}, {TOUCH + 1.6 + d, -p - 1}, {RIP + 0.25 + d, -p + 6},
                        {RIP + 1.15 + d, a}, {RIP + 2.1 + d, a * 2.3}, {IN + 0.7 + d, end}};
            case TRANSWARP -> {
                // One behind the other in the one tunnel.
                double g = ship.order() * la * 1.15;
                yield new double[][] {{0, -l * 11}, {6, -l * 7 - g}, {11, -l * 3.2 - g}, {TOUCH, -la * 2.4 - g},
                    {RIP - 0.2, -la * 1.7 - g}, {RIP + 0.35 + d, 0}, {RIP + 1.1 + d, la * 1.4},
                    {RIP + 2.4 + d, end * 0.72}, {IN + 1.7 + d, end}};
            }
            case RIPTIDE -> {
                double m = TOUCH + d;
                yield new double[][] {{0, -l * 9}, {4, -l * 6}, {m - 3.4, -l * 1.5}, {m, -la * 0.12},
                    {m + 2.2, la * 0.05}, {m + 4, end * 0.5}, {m + 5.8, end}};
            }
        };
    }

    /** @return when the first of them breaks in; by Riptide, when the stream has hold of her */
    public static double tear(Warp.Kind way) {
        return way == Warp.Kind.RIPTIDE ? TOUCH : RIP;
    }

    /**
     * @param q seconds from her own tear
     * @return the Movie's clock
     */
    public double clock(double q) {
        return q + tear(stage.way()) + delay;
    }

    /** @return how long after the first she comes, seconds */
    public double delay() {
        return delay;
    }

    /** @return where she comes through: on the bubble's wall, in the tunnel's, or at the stream's skin */
    public double[] hole() {
        return hole.clone();
    }

    /** @return the way out of what she comes through, unit */
    public double[] out() {
        if (stage.way() != Warp.Kind.NORMAL) {
            double a = ChaseBerths.round(stage.way(), ship.berth());
            return new double[] {Math.cos(a), Math.sin(a), 0};
        }
        double[] r = stage.radii();
        return unit(new double[] {hole[0] / (r[0] * r[0]), hole[1] / (r[1] * r[1]), hole[2] / (r[2] * r[2])});
    }

    /** @return by Transwarp, the way from the hole back along the tunnel she comes by, unit */
    public double[] away() {
        return awayFrom(Warp.Kind.TRANSWARP);
    }

    static double[] awayFrom(Warp.Kind way) {
        double a = ChaseBerths.round(way, 0);
        return unit(new double[] {Math.cos(a) * 0.52, Math.sin(a) * 0.52, -0.85});
    }

    /** @return by Transwarp, the way the wall is blown in where they come through: in, and on ahead */
    public static double[] inward(double[] out) {
        return unit(new double[] {-out[0] * 0.8, -out[1] * 0.8, 0.75});
    }

    /**
     * @param t the Movie's clock
     * @return by Transwarp, how far the head of the tunnel they come by still is from the wall, in the chased ship's
     *     lengths
     */
    public static double head(double t) {
        return keyed(new double[][] {{0, 9}, {6, 5}, {11, 1.8}, {TOUCH, 0}}, t);
    }

    /** @return the place {@code s} metres on from where she comes through */
    public double[] along(double s) {
        double at = s + run[FAR];
        if (at < 0) {
            // Further off than the Movie begins: straight on back.
            return plus(way[0], unit(less(way[1], way[0])), at);
        }
        double here = Math.min(at, run[FAR + NEAR] - 0.01);
        int i = Arrays.binarySearch(run, here);
        int b = i >= 0 ? Math.max(1, i) : -i - 1;
        double k = (here - run[b - 1]) / (run[b] - run[b - 1]);
        return mix(way[b - 1], way[b], k);
    }

    /** @return how far she is from where she comes through, metres along her way: negative before it */
    public double gone(double t) {
        if (t < 0) {
            // The Movie begins with her standing still. She comes in evenly from further off and eases into that.
            double[][] k = keys;
            return k[0][1] + (t + 1 - Math.exp(t)) * (k[1][1] - k[0][1]) / (k[1][0] - k[0][0]);
        }
        return keyed(keys, t);
    }

    /** @return the way she goes when she is {@code s} metres on, unit */
    private double[] tangent(double s) {
        return unit(less(along(s + 4), along(s - 4)));
    }

    /**
     * The way her bow lies. The Movie's curves run a little past the end of her way, where it has no direction left and
     * her bow would flick round to the other ship's: she holds the last she had. And it takes four metres of the way on
     * each side of her, for ships of its own size; the longer the ships, the wider their ways bend.
     */
    private double[] heading(double s) {
        double on = Math.min(s, run[FAR + NEAR] - run[FAR]);
        double reach = 4 * Math.max(1, stage.longest() / 64);
        return unit(less(along(on + reach), along(on - reach)));
    }

    /**
     * @param t the Movie's clock
     * @param calm whether the viewer asked for less motion: nothing shakes then, and she does not roll. The Movie
     *     stills only the shaking; here a roll is felt, for the player may be watching from aboard her
     * @return how she is
     */
    public Pose pose(double t, boolean calm) {
        double s = gone(t);
        double[] tan = tangent(s);
        return stage.way() == Warp.Kind.NORMAL ? bursting(t, s, tan, calm) : joining(t, s, tan, calm);
    }

    private Pose bursting(double t, double s, double[] tan, boolean calm) {
        double d = delay;
        int n = ship.berth();
        double l = stage.length();
        double[] at = along(s);
        double strain = WarpMotion.bump(t, TOUCH + d * 0.5, TOUCH + 1 + d * 0.5, RIP - 0.2 + d, RIP + 0.3 + d);
        double face = WarpMotion.ease(RIP + 0.8 + d, IN + 0.8 + d, t);
        double drift = WarpMotion.ease(IN + d, IN + 2 + d, t)
                + (n > 0 ? 0.5 * (1 - WarpMotion.ease(RIP - 1, RIP + d, t)) : 0);
        double[] goal = n > 0 ? new double[] {0, at[1] * 0.55, l * (n == 4 ? 0 : 0.32)}
                : new double[] {0, 0, stage.host()[2] * 0.12};
        double[] to = unit(mix(heading(s), unit(less(goal, at)), face * (n > 0 ? 0.7 : 0.86)));
        at = plus(at, new double[] {WarpMotion.wob(t * 0.8, 1 + n * 2) * l * 0.015,
            WarpMotion.wob(t * 0.7, 2 + n * 3) * l * 0.02, WarpMotion.wob(t * 0.5, 3 + n) * l * 0.03},
                drift * still(t));
        if (!calm) {
            at = plus(at, jolt(t, n), strain * 0.5);
        }
        double bank = 0.42 * WarpMotion.bump(t, TOUCH - 5, TOUCH - 2, RIP + d, RIP + 2 + d)
                - (n % 2 != 0 ? -0.5 : 0.3) * WarpMotion.bump(t, RIP + 0.5 + d, RIP + 1.6 + d, IN + d, IN + 1.5 + d)
                + 0.05 * WarpMotion.wob(t, 5 + n);
        return new Pose(at, tan, frame(level(to, t), calm ? 0 : bank * still(t)), strain, 1, 1);
    }

    private Pose joining(double t, double s, double[] tan, boolean calm) {
        double d = delay;
        int n = ship.berth();
        double la = stage.longest();
        boolean tunnel = stage.way() == Warp.Kind.TRANSWARP;
        double meet = TOUCH + d;
        double in = tunnel ? RIP + 0.35 + d : meet + 2.2;
        double q = t - in;
        double face = WarpMotion.ease(in + 1.2, in + 4, t) * 0.5;
        double settle = WarpMotion.ease(in + 2, in + 4.5, t);
        double[] at = along(s);
        double[] to = unit(mix(heading(s), unit(less(new double[] {0, at[1] * 0.4, at[2] * 0.6}, at)), face));
        double strain = tunnel ? WarpMotion.bump(t, TOUCH, TOUCH + 1, RIP - 0.2, RIP + 0.3)
                : WarpMotion.bump(t, meet - 1.7, meet + 0.4, meet + 1.8, meet + 4.6) * 0.12;
        at = plus(at, new double[] {WarpMotion.wob(t * 0.8, 1 + n * 2) * la * 0.05,
            WarpMotion.wob(t * 0.7, 2 + n * 3) * la * 0.06, WarpMotion.wob(t * 0.5, 3 + n) * la * 0.12},
                (0.35 + 0.65 * settle) * still(t));
        if (!calm) {
            at = plus(at, jolt(t, n), strain * 0.5);
        }
        double side = n % 2 != 0 ? -1 : 1;
        double roll = (tunnel ? 0.05 : 0.06) * WarpMotion.wob(t, 5 + n)
                + (tunnel ? side * (q > 0 ? 2.3 * Math.exp(-q * 1.15) : 0)
                : side * 0.45 * WarpMotion.bump(t, meet + 1.4, meet + 2.6, meet + 3.4, meet + 5.4));
        return new Pose(at, tan, frame(level(to, t), calm ? 0 : roll * still(t)), strain,
                tunnel ? 1 + 0.35 * WarpMotion.bump(q, -0.5, 0, 0.2, 1) : 1,
                1 + (tunnel ? WarpMotion.bump(q, -3, -0.4, 0.4, 2) : 0));
    }

    private static double[] jolt(double t, int n) {
        return new double[] {WarpMotion.jolt(t, 1 + n), WarpMotion.jolt(t, 4 + n), WarpMotion.jolt(t, 7 + n)};
    }

    /** As it ends she is as she really flies: level, on the chased ship's own course, and in her own place. */
    private static double still(double t) {
        return 1 - WarpMotion.ease(END - 3.5, END - 0.2, t);
    }

    private static double[] level(double[] to, double t) {
        return unit(mix(to, AHEAD, 1 - still(t)));
    }

    /** The Movie's {@code frame}: right, up and ahead, rolled about ahead. */
    static double[][] frame(double[] ahead, double roll) {
        double[] f = unit(ahead);
        double[] r = unit(new double[] {f[2], 0, -f[0]});
        double[] u = {f[1] * r[2] - f[2] * r[1], f[2] * r[0] - f[0] * r[2], f[0] * r[1] - f[1] * r[0]};
        double c = Math.cos(roll);
        double s = Math.sin(roll);
        double[] right = new double[3];
        double[] up = new double[3];
        for (int a = 0; a < 3; a++) {
            right[a] = r[a] * c + u[a] * s;
            up[a] = u[a] * c - r[a] * s;
        }
        return new double[][] {right, up, f};
    }

    /** The Movie's {@code keys}: smooth between them, and never past one. */
    static double keyed(double[][] k, double t) {
        int n = k.length;
        if (t <= k[0][0]) {
            return k[0][1];
        }
        if (t >= k[n - 1][0]) {
            return k[n - 1][1];
        }
        int i = 0;
        while (t > k[i + 1][0]) {
            i++;
        }
        double h = k[i + 1][0] - k[i][0];
        double u = (t - k[i][0]) / h;
        double u2 = u * u;
        double u3 = u2 * u;
        return (2 * u3 - 3 * u2 + 1) * k[i][1] + (u3 - 2 * u2 + u) * h * slope(k, i) + (3 * u2 - 2 * u3) * k[i + 1][1]
                + (u3 - u2) * h * slope(k, i + 1);
    }

    private static double slope(double[][] k, int j) {
        if (j <= 0 || j >= k.length - 1) {
            return 0;
        }
        double a = (k[j][1] - k[j - 1][1]) / (k[j][0] - k[j - 1][0]);
        double b = (k[j + 1][1] - k[j][1]) / (k[j + 1][0] - k[j][0]);
        return a * b <= 0 ? 0 : 2 * a * b / (a + b);
    }

    static double length(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }

    static double[] unit(double[] v) {
        double l = length(v);
        return l == 0 ? new double[3] : new double[] {v[0] / l, v[1] / l, v[2] / l};
    }

    static double[] less(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    static double[] plus(double[] p, double[] v, double by) {
        return new double[] {p[0] + v[0] * by, p[1] + v[1] * by, p[2] + v[2] * by};
    }

    static double[] times(double[] v, double k) {
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }

    static double[] mix(double[] a, double[] b, double k) {
        return new double[] {a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k};
    }
}
