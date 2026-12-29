package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.List;

/**
 * Where a ship that breaks into another's warp is drawn, and the bubble that then holds them both. She really keeps
 * four hundred metres off (ADR-0187), and until the tear she is not there at all; the Movie has her nose against the
 * wall. So for the length of the film she is drawn there, comes in beside the other, and then slides out to where she
 * really is. Every place is in metres on the other ship's axes from her middle: across, up, toward her bow.
 */
public final class BreachPlace {

    /** What the server keeps between a guest and the hulls of the bubble, metres. */
    public static final double OFF = 400;

    private static final double[][] FROM = {unit(0.44, 0.30, -0.85), unit(0.34, 0.88, -0.32), unit(0.34, -0.88, -0.32)};

    private BreachPlace() {
    }

    /**
     * One break-in's sizes.
     *
     * @param way which kind of warp it is in
     * @param side the side she comes in on: 0 behind, 1 above, 2 below
     * @param host the other's breadth, height and length
     * @param guest hers
     * @param round how wide the tunnel or the stream is round the other: its radius, metres; the bubble's wall is taken
     *     from the other's own size
     * @param rest where she really is, or will be
     */
    public record Scene(Warp.Kind way, int side, double[] host, double[] guest, double round, double[] rest) {

        /** @return the other's length */
        public double hostLength() {
            return WarpMotion.shipLength(host[0], host[1], host[2]);
        }

        /** @return her length */
        public double guestLength() {
            return WarpMotion.shipLength(guest[0], guest[1], guest[2]);
        }
    }

    /**
     * How wide the tunnel or the stream has to be for her to come in beside the other, metres.
     *
     * @param way which kind of warp it is
     * @param side the side she comes in on
     * @param host the other's breadth, height and length
     * @param guest hers
     * @return its radius; at least what it is round the other alone
     */
    public static double round(Warp.Kind way, int side, double[] host, double[] guest) {
        Scene alone = new Scene(way, side, host, guest, 1, new double[3]);
        double[] beside = near(alone);
        return Math.max(alone.hostLength() * (way == Warp.Kind.TRANSWARP ? TranswarpMotion.TUNNEL_RADIUS : 0.95),
                Math.hypot(beside[0], beside[1]) + alone.guestLength() * 0.6);
    }

    /**
     * How much wider than her own the other's bubble is drawn while she who breaks in leans on it, so that a big one's
     * nose does not go through a small one's hull.
     *
     * @return 1 or more
     */
    public static double swell(Scene s) {
        double k = 1;
        while (k < 40 && meet(s, leaning(s, k))) {
            k *= 1.06;
        }
        return k;
    }

    /** Where she is as far in as she leans, the bubble being {@code k} times its own size. */
    private static double[] leaning(Scene s, double k) {
        double[] in = in(s);
        return plus(wall(s, k), in, -half(s.guest(), in) + s.guestLength() * 0.03);
    }

    private static double[] wall(Scene s, double k) {
        double[] d = from(s);
        double[] r = WarpMotion.bubbleRadii(s.host()[0], s.host()[1], s.host()[2]);
        return new double[] {d[0] * r[0] * k, d[1] * r[1] * k, d[2] * r[2] * k};
    }

    /** Whether the two hulls, a little room round them, meet with hers at {@code at}. */
    private static boolean meet(Scene s, double[] at) {
        double room = 0.03 * (s.hostLength() + s.guestLength());
        for (int a = 0; a < 3; a++) {
            if (Math.abs(at[a]) >= (s.host()[a] + s.guest()[a]) / 2 + room) {
                return false;
            }
        }
        return true;
    }

    /**
     * Where she will be put, before this client has been shown it.
     *
     * @return the middle of her place
     */
    public static double[] rest(int side, double[] host, double[] guest) {
        double r = Math.sqrt(guest[0] * guest[0] + guest[1] * guest[1] + guest[2] * guest[2]) / 2;
        return switch (side) {
            case 1 -> new double[] {0, host[1] / 2 + OFF + r, 0};
            case 2 -> new double[] {0, -host[1] / 2 - OFF - r, 0};
            default -> new double[] {0, 0, -host[2] / 2 - OFF - r};
        };
    }

    /** @return the way from the other to where she comes in, unit */
    public static double[] from(Scene s) {
        double[] d = FROM[Math.floorMod(s.side(), FROM.length)];
        if (s.way() == Warp.Kind.NORMAL) {
            return d.clone();
        }
        // A tunnel and a stream have no wall astern: she comes in from their side.
        return s.side() == 0 ? unit(0.866, 0.5, 0) : unit(0.45, Math.signum(d[1]), 0);
    }

    /** @return where on what holds the other in she comes through */
    public static double[] hole(Scene s) {
        double[] d = from(s);
        if (s.way() == Warp.Kind.NORMAL) {
            return wall(s, swell(s));
        }
        double z = s.way() == Warp.Kind.TRANSWARP ? s.hostLength() * 0.22 : 0;
        return new double[] {d[0] * s.round(), d[1] * s.round(), z};
    }

    /** @return the way out of the wall there, unit */
    public static double[] out(Scene s) {
        double[] d = from(s);
        if (s.way() != Warp.Kind.NORMAL) {
            return d;
        }
        double[] r = WarpMotion.bubbleRadii(s.host()[0], s.host()[1], s.host()[2]);
        return unit(d[0] / r[0], d[1] / r[1], d[2] / r[2]);
    }

    /** @return the way she drives in, unit: in through the wall, and on ahead */
    public static double[] in(Scene s) {
        double[] n = out(s);
        double ahead = s.way() == Warp.Kind.NORMAL ? 0.62 : 0.75;
        return unit(-0.8 * n[0], -0.8 * n[1], -0.8 * n[2] + ahead);
    }

    /** @return beside the other, as near as the two hulls let her come */
    public static double[] near(Scene s) {
        double[] d = from(s);
        double gap = 0.12 * (s.hostLength() + s.guestLength());
        double far = Double.POSITIVE_INFINITY;
        // Out along d until the two boxes, a little apart, no longer meet: on whichever axis that is soonest.
        for (int a = 0; a < 3; a++) {
            if (Math.abs(d[a]) > 1e-6) {
                far = Math.min(far, ((s.host()[a] + s.guest()[a]) / 2 + gap) / Math.abs(d[a]));
            }
        }
        return new double[] {d[0] * far, d[1] * far, d[2] * far};
    }

    /**
     * @param s the sizes
     * @param q seconds from the tear
     * @return where her middle is drawn
     */
    public static double[] at(Scene s, double q) {
        double la = s.guestLength();
        double[] hole = hole(s);
        double[] in = in(s);
        double[] beside = near(s);
        double[] p;
        switch (s.way()) {
            case TRANSWARP -> {
                double along = la * keys(q, new double[][] {{-5, -4}, {-3, -2.4}, {-0.2, -1.7}, {0.35, 0}, {1.1, 1}});
                p = mix(plus(hole, in, along), beside, WarpMotion.ease(0.7, 4.2, q));
            }
            case RIPTIDE -> {
                double[] meet = plus(hole, from(s), half(s.guest(), from(s)) + la * 0.12);
                double[] far = plus(meet, from(s), la * 1.4);
                far[2] -= la * 3.2;
                p = mix(mix(far, meet, WarpMotion.ease(-5, 0, q)), beside, WarpMotion.ease(1.4, 5.2, q));
            }
            default -> {
                double touch = half(s.guest(), in);
                double back = la * keys(q, new double[][] {{-5, 5}, {-4.4, 1}, {-4, 0.09}, {-2, 0.015}, {-0.1, -0.03}});
                p = mix(plus(hole, in, -touch - back), beside, keys(q, new double[][] {{-0.1, 0}, {0.35, 0.24},
                    {1.15, 0.64}, {2.1, 0.86}, {4, 1}}));
            }
        }
        return mix(p, s.rest(), WarpMotion.ease(Math.min(5.2, BreachFilm.HEALED), BreachFilm.LAST, q));
    }

    /**
     * How much of the wall her hole takes: the shader's sizes are for a ship as long as the wall is far from its
     * middle.
     *
     * @return 1 for the Movie's two ships
     */
    public static double size(Scene s) {
        double[] hole = hole(s);
        return Math.max(0.16, Math.min(1.35, s.guestLength() / Math.max(1, length(hole)) / 1.15));
    }

    /**
     * The bubble that holds them all.
     *
     * @param middle its middle
     * @param radii its radii, across, up and along
     */
    public record Bubble(double[] middle, double[] radii) {
    }

    /** One ship in it: her middle, her breadth, height and length, and how much of her it holds yet, 0 to 1. */
    public record Held(double[] middle, double[] size, double much) {
    }

    /**
     * @param host the other's breadth, height and length
     * @param swell how much wider than her own it is drawn ({@link #swell}), 1 when nobody leans on it
     * @param guests those with her, on her axes
     * @return the other's own bubble, stretched and moved until every guest's box is inside it
     */
    public static Bubble bubble(double[] host, double swell, List<Held> guests) {
        double[] alone = WarpMotion.bubbleRadii(host[0], host[1], host[2]);
        for (int a = 0; a < 3; a++) {
            alone[a] *= swell;
        }
        double[] middle = new double[3];
        double[] radii = alone.clone();
        double most = 0;
        double[] low = {-alone[0], -alone[1], -alone[2]};
        double[] high = alone.clone();
        for (Held g : guests) {
            double[] r = WarpMotion.bubbleRadii(g.size()[0], g.size()[1], g.size()[2]);
            most = Math.max(most, g.much());
            for (int a = 0; a < 3; a++) {
                low[a] = Math.min(low[a], mix(-alone[a], g.middle()[a] - r[a], g.much()));
                high[a] = Math.max(high[a], mix(alone[a], g.middle()[a] + r[a], g.much()));
            }
        }
        for (int a = 0; a < 3; a++) {
            middle[a] = (low[a] + high[a]) / 2;
            radii[a] = (high[a] - low[a]) / 2;
        }
        double reach = corners(middle, radii, new double[3], host);
        for (Held g : guests) {
            reach = Math.max(reach, mix(0, corners(middle, radii, g.middle(), g.size()), g.much()));
        }
        double k = Math.max(1, reach * 1.04);
        for (int a = 0; a < 3; a++) {
            radii[a] *= mix(1, k, most);
        }
        return new Bubble(middle, radii);
    }

    /** How far out the farthest corner of a box is, in the bubble's radii. */
    private static double corners(double[] middle, double[] radii, double[] at, double[] size) {
        double sum = 0;
        for (int a = 0; a < 3; a++) {
            double d = (Math.abs(at[a] - middle[a]) + size[a] / 2) / radii[a];
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    /** Half of what a hull whose bow is ahead measures along {@code d}. */
    private static double half(double[] size, double[] d) {
        // An ellipsoid's, not its box's: a bow has no corners.
        double sum = 0;
        for (int a = 0; a < 3; a++) {
            sum += size[a] * size[a] / 4 * d[a] * d[a];
        }
        return Math.sqrt(sum);
    }

    /** Between keys, half a straight line and half an eased one, as the Movie moves her. */
    private static double keys(double t, double[][] k) {
        if (t <= k[0][0]) {
            return k[0][1];
        }
        for (int i = 0; i < k.length - 1; i++) {
            if (t < k[i + 1][0]) {
                double u = (t - k[i][0]) / (k[i + 1][0] - k[i][0]);
                return k[i][1] + (k[i + 1][1] - k[i][1]) * (u * u * (3 - 2 * u) + u) / 2;
            }
        }
        return k[k.length - 1][1];
    }

    private static double length(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }

    private static double[] unit(double x, double y, double z) {
        double l = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / l, y / l, z / l};
    }

    private static double[] plus(double[] p, double[] v, double by) {
        return new double[] {p[0] + v[0] * by, p[1] + v[1] * by, p[2] + v[2] * by};
    }

    private static double[] mix(double[] a, double[] b, double k) {
        return new double[] {mix(a[0], b[0], k), mix(a[1], b[1], k), mix(a[2], b[2], k)};
    }

    private static double mix(double a, double b, double k) {
        return a + (b - a) * k;
    }
}
