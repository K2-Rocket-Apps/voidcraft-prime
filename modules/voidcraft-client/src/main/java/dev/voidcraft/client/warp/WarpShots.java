package dev.voidcraft.client.warp;

/**
 * Where the Warp camera stands: the bridge demo Movie's own camera direction for a normal warp ({@code movie.js},
 * {@code shotTrip}), as pure functions of the warp's clocks. Every place is in metres on her own axes from her middle:
 * across to her model {@code +x}, up, and toward her bow.
 */
public final class WarpShots {

    /** The angles a viewer may hold instead of the Movie's own cutting, in order. */
    public enum Angle {
        /** The Movie's direction: it cuts from shot to shot. */
        MOVIE(null),
        FRONT(new double[] {0.42, 0.16, 1}),
        SIDE(new double[] {1, 0.14, 0.12}),
        BEHIND(new double[] {-0.3, 0.34, -1}),
        ABOVE(new double[] {0.22, 1, -0.42});

        private final double[] from;

        Angle(double[] from) {
            this.from = from;
        }

        /** @return which way from what is watched the camera is: across, up, along; null for the Movie's own */
        double[] from() {
            return from == null ? null : from.clone();
        }

        /**
         * @param step 1 for the next, -1 for the one before
         * @return that angle, round and round
         */
        public Angle next(int step) {
            return values()[Math.floorMod(ordinal() + step, values().length)];
        }
    }

    /**
     * One frame's camera.
     *
     * @param eye where it is: across, up, along
     * @param at what it looks at
     * @param roll how far it leans, radians
     * @param zoom how far its lens is opened, 1 as the Movie has it from outside; more is wider
     */
    public record Shot(double[] eye, double[] at, double roll, double zoom) {

        /** With the lens as it is. */
        public Shot(double[] eye, double[] at, double roll) {
            this(eye, at, roll, 1);
        }

        /** @return the same from elsewhere: what is seen, with its lens and its lean, moved */
        public Shot moved(double[] by) {
            return new Shot(new double[] {eye[0] + by[0], eye[1] + by[1], eye[2] + by[2]},
                    new double[] {at[0] + by[0], at[1] + by[1], at[2] + by[2]}, roll, zoom);
        }
    }

    /** Half the height of what the Movie's lens takes in from outside, a metre off. */
    public static final double LENS = 0.42;

    /** @return the vertical field of view of a shot, degrees */
    public static double fov(double zoom) {
        return 2 * Math.toDegrees(Math.atan(LENS * zoom));
    }

    /**
     * The Movie takes in more height when its window is narrow, so that as much is seen to the sides.
     *
     * @param aspect how much wider the picture is than high
     * @return half the height of what the lens takes in, a metre off
     */
    public static double lens(double aspect) {
        return Math.min(0.95, Math.max(LENS, 0.6 / Math.max(1e-3, aspect)));
    }

    /** @return the vertical field of view of a shot in a picture of that shape, degrees */
    public static double fov(double zoom, double aspect) {
        return 2 * Math.toDegrees(Math.atan(lens(aspect) * zoom));
    }

    /** How long the arrival is watched before the viewer is back in their own eyes, seconds. */
    public static final double ARRIVAL_WATCHED = 5.0;
    /** How long a shot under way lasts, about: the Movie's six over its 31 seconds. */
    private static final double SHOT_SECONDS = 31.0 / 6;
    private static final int SHOTS = 6;
    /** How far the tunnel's fly-by turns from the middle of a group to her own ship. */
    private static final double KEEP = 0.7;

    private WarpShots() {
    }

    /**
     * The ships in the picture: one, or a group flying together, as the Movie's {@code stageTrip} sizes them.
     *
     * @param la the longest ship's length, metres
     * @param own her own length, metres: what a shot of her alone is measured in
     * @param g how big all of them are to the camera, metres
     * @param tunnel how wide the transwarp tunnel round them is, metres
     * @param origin the leader's place, metres on her own ship's axes from her middle
     * @param centre the middle of them all, the same way
     * @param many 0 for one ship, 1 for a group; between them while one becomes the other
     */
    public record Flock(double la, double own, double g, double tunnel, double[] origin, double[] centre, double many) {

        /** @return one ship alone */
        public static Flock alone(double la) {
            return new Flock(la, la, la * 0.85, la * TranswarpMotion.TUNNEL_RADIUS, new double[3], new double[3], 0);
        }

        /**
         * @param la the longest ship's length
         * @param places each ship's place, the leader's first
         * @return all of them
         */
        public static Flock of(double la, java.util.List<double[]> places) {
            if (places.size() < 2) {
                return alone(la);
            }
            double[] low = places.get(0).clone();
            double[] high = places.get(0).clone();
            for (double[] p : places) {
                for (int a = 0; a < 3; a++) {
                    low[a] = Math.min(low[a], p[a]);
                    high[a] = Math.max(high[a], p[a]);
                }
            }
            double[] c = new double[3];
            for (int a = 0; a < 3; a++) {
                c[a] = (low[a] + high[a]) / 2;
            }
            double across = 0;
            for (double[] p : places) {
                across = Math.max(across, Math.hypot(p[0] - c[0], p[1] - c[1]));
            }
            // The Movie's own sizes for its five places; wider for more, and for hulls that keep farther apart.
            double g = Math.max(la * (places.size() > 3 ? 1.95 : 1.7), across * 1.56);
            return new Flock(la, la, g, Math.max(la * 2.7, across * 2), places.get(0).clone(), c, 1);
        }

        /** @return the same, her own ship being {@code own} metres long */
        public Flock with(double own) {
            return new Flock(la, own, g, tunnel, origin, centre, many);
        }

        /** @return {@code k} of the way from one to the other */
        public static Flock mix(Flock a, Flock b, double k) {
            double[] o = new double[3];
            double[] c = new double[3];
            for (int i = 0; i < 3; i++) {
                o[i] = lerp(a.origin[i], b.origin[i], k);
                c[i] = lerp(a.centre[i], b.centre[i], k);
            }
            return new Flock(lerp(a.la, b.la, k), lerp(a.own, b.own, k), lerp(a.g, b.g, k), lerp(a.tunnel, b.tunnel,
                    k), o, c,
                    lerp(a.many, b.many, k));
        }
    }

    /** A shot taken about a point of its own. */
    private static Shot about(double[] p, Shot shot) {
        for (int a = 0; a < 3; a++) {
            shot.eye()[a] += p[a];
            shot.at()[a] += p[a];
        }
        return shot;
    }

    /**
     * A held angle.
     *
     * @param angle the angle, not {@link Angle#MOVIE}
     * @param la her length ({@link WarpMotion#shipLength})
     * @return the shot
     */
    public static Shot held(Angle angle, double la) {
        return held(angle, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot held(Angle angle, Flock f) {
        double la = f.la();
        double[] d = angle.from;
        double far = (f.g() * 2.6 + la * 0.7) / Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        return about(f.centre(), new Shot(new double[] {d[0] * far, d[1] * far, d[2] * far}, new double[3], 0));
    }

    /**
     * How far along her lane a held angle looks, so that what she goes through or comes out of is in the picture with
     * her: from her side and from above, half way to it. From ahead and behind it is in the picture already.
     *
     * @param angle the angle
     * @param through where it is, her lengths from her place
     * @param k seconds from the jump, NaN when she is not going
     * @param q seconds from the drop-out, NaN when she is not coming
     * @return her lengths along her bow
     */
    public static double toward(Angle angle, double through, double k, double q) {
        if (angle != Angle.SIDE && angle != Angle.ABOVE) {
            return 0;
        }
        return through * 0.5 * together(k, q);
    }

    /**
     * How much further back a held angle stands meanwhile, so that she and all of what she goes through fit in it.
     *
     * @param angle the angle
     * @param through where it is, her lengths from her place
     * @param k seconds from the jump, NaN when she is not going
     * @param q seconds from the drop-out, NaN when she is not coming
     * @return times as far, 1 or more
     */
    public static double back(Angle angle, double through, double k, double q) {
        if (angle != Angle.SIDE && angle != Angle.ABOVE) {
            return 1;
        }
        // Half of what has to fit, over what does from the angle's own distance; the picture is lower than it is wide.
        double needs = (Math.abs(through) * 0.5 + 1.2) / (angle == Angle.SIDE ? 1.9 : 1.5);
        return 1 + Math.max(0, needs - 1) * together(k, q);
    }

    /** How far the view has turned from her alone to her and what she goes through, 0 to 1. */
    private static double together(double k, double q) {
        return !Double.isNaN(k) ? WarpMotion.ease(-3.4, -1.4, k)
                : !Double.isNaN(q) ? 1 - WarpMotion.ease(0.4, 3, q) : 0;
    }

    /**
     * While her field charges and she comes about: off her bow, closing slowly.
     *
     * @param seconds how long the camera has watched
     * @param la her length
     * @return the shot
     */
    public static Shot charging(double seconds, double la) {
        return charging(seconds, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot charging(double seconds, Flock f) {
        double la = f.la();
        double g = f.g();
        double k = 0.5 - 0.5 * Math.cos(Math.min(seconds / 24, 1) * Math.PI);
        return about(f.centre(), new Shot(
                new double[] {g * lerp(1.9, 1.15, k), g * lerp(0.62, 0.42, k), g * lerp(2.5, 1.7, k)
                + la * 0.6},
                new double[] {0, 0, la * 0.1}, 0.07));
    }

    /**
     * Her leaving: from behind her quarter, looking away down the lane she goes down.
     *
     * @param k seconds from the snap
     * @param la her length
     * @return the shot
     */
    public static Shot leaving(double k, double la) {
        return leaving(k, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot leaving(double k, Flock f) {
        double la = f.la();
        double g = f.g();
        double e = WarpMotion.ease(-3.3, 2, k);
        return about(f.origin(), new Shot(
                new double[] {-g * (1.25 - 0.5 * e), g * 0.62 + la * 0.1, -g * 2.1 - la * 1.5},
                new double[] {g * 0.1, 0, la * (1.2 + 2.6 * e)}, -0.05 + 0.05 * e));
    }

    /**
     * Under way: a new angle every few seconds, all six on a trip as long as the Movie's.
     *
     * @param gone seconds since the snap
     * @param left seconds to the drop-out
     * @param sway where she is about her place, in her lengths ({@link WarpMotion#sway})
     * @param la her length
     * @return the shot
     */
    public static Shot underWay(double gone, double left, double[] sway, double la) {
        return underWay(gone, left, sway, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot underWay(double gone, double left, double[] sway, Flock f) {
        double la = f.la();
        double own = f.own();
        double g = f.g();
        double whole = Math.max(0.1, gone + left);
        int cuts = Math.max(1, (int) Math.round(whole / SHOT_SECONDS));
        double u = Math.max(0, Math.min(1, gone / whole)) * cuts;
        int shot = Math.min(cuts - 1, (int) u);
        double k = u - shot;
        double[] c = new double[3];
        Shot s = switch (shot % SHOTS) {
            case 0 -> new Shot(new double[] {g * 2.35, g * 0.35, lerp(g * 1.2, -g * 0.5, k)}, c, 0.05);
            case 1 -> new Shot(new double[] {-g * 0.95, -g * 0.22, g * lerp(2.6, 2, k) + la * 0.4}, c, -0.08);
            case 2 -> new Shot(new double[] {own * (sway[0] - 0.95), own * (sway[1] - 0.36),
                own * (sway[2] + lerp(1.15, 0.1, k))}, new double[] {own * sway[0], own * sway[1],
                    own * (sway[2] + 0.08)}, 0.14);
            case 3 -> new Shot(new double[] {g * 0.45, g * 0.95, -g * lerp(2.6, 2.1, k) - la * 0.9},
                    new double[] {0, 0, la * 2}, 0);
            case 4 -> {
                double a = lerp(0.4, 2.2, k);
                yield new Shot(new double[] {Math.sin(a) * g * 2.4, g * 0.55, Math.cos(a) * g * 2.4}, c, -0.05);
            }
            default -> new Shot(new double[] {g * 1.3, -g * 0.5, g * lerp(1.4, 2.4, k)}, c, 0.08);
        };
        // The third keeps beside her own ship; the rest take in all of them.
        return shot % SHOTS == 2 ? s : about(f.centre(), s);
    }

    /**
     * Her arrival: round her from off her bow as her bubble goes.
     *
     * @param q seconds from the drop-out
     * @param la her length
     * @return the shot
     */
    public static Shot arriving(double q, double la) {
        return arriving(q, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot arriving(double q, Flock f) {
        double la = f.la();
        double g = f.g();
        double k = WarpMotion.ease(1.4, 7, q);
        double a = lerp(0.62, 2.5, k);
        double r = g * lerp(2.7, 2.3, k) + la * 0.8;
        return about(f.centre(), new Shot(
                new double[] {Math.sin(a) * r, g * lerp(0.4, 0.55, k), Math.cos(a) * r}, new double[3],
                0.06 - 0.1 * k));
    }

    /**
     * Going into transwarp: from farther back, past her to the hole she goes down.
     *
     * @param k seconds from the jump
     * @param la her length
     * @return the shot
     */
    public static Shot transwarpLeaving(double k, double la) {
        return transwarpLeaving(k, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot transwarpLeaving(double k, Flock f) {
        double la = f.la();
        double g = f.g();
        double e = WarpMotion.ease(-3.3, 2, k);
        double on = la * (TranswarpMotion.HOLE_AHEAD - 3.6);
        return about(f.origin(), new Shot(
                new double[] {-g * (1.25 - 0.5 * e) * 1.25, g * 0.62 + la * 0.1, on - g * 2.1 - la * 1.5},
                new double[] {la * 0.15, 0, on + la * (1.6 + 1.2 * e)}, -0.05 + 0.05 * e));
    }

    /**
     * Coming out of transwarp: the way out first, then round her as she slows out of it.
     *
     * @param q seconds from the drop-out
     * @param la her length
     * @return the shot
     */
    public static Shot transwarpArriving(double q, double la) {
        return transwarpArriving(q, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot transwarpArriving(double q, Flock f) {
        double la = f.la();
        Shot round = arriving(q, f);
        double hole = 0.6 * TranswarpMotion.HOLE_BEHIND * la * (1 - WarpMotion.ease(-0.4, 1.4, q));
        return new Shot(round.eye(), new double[] {f.centre()[0], f.centre()[1], f.centre()[2] + hole}, 0.05);
    }

    /**
     * In the transwarp tunnel: the Movie's six angles, never outside its wall.
     *
     * @param gone seconds since the jump
     * @param left seconds to the drop-out
     * @param pose where she is about her place
     * @param la her length
     * @return the shot
     */
    public static Shot tunnel(double gone, double left, TranswarpMotion.Pose pose, double la) {
        return tunnel(gone, left, pose, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot tunnel(double gone, double left, TranswarpMotion.Pose pose, Flock f) {
        double la = f.la();
        double g = f.g();
        double r = f.tunnel();
        double whole = Math.max(0.1, gone + left);
        int cuts = Math.max(1, (int) Math.round(whole / SHOT_SECONDS));
        double u = Math.max(0, Math.min(1, gone / whole)) * cuts;
        int shot = Math.min(cuts - 1, (int) u);
        double k = u - shot;
        double[] c = new double[3];
        Shot s = switch (shot % SHOTS) {
            case 0 -> new Shot(new double[] {r * 0.32, r * 0.42, -g * 1.7 - la * 1.7},
                    new double[] {0, 0, la * 2}, 0.1);
            case 1 -> new Shot(new double[] {-r * 0.45, -r * 0.2, g * 1.2 + la * lerp(1.8, 1.2, k)}, c, -0.12);
            case 2 -> new Shot(new double[] {r * 0.74, r * 0.12, lerp(la * 1.2, -la * 0.7, k)},
                    // The group goes by with her own ship kept in the picture.
                    new double[] {-f.centre()[0] * KEEP, -f.centre()[1] * KEEP,
                        la * 0.1 - f.centre()[2] * KEEP}, 0.08);
            case 3 -> new Shot(new double[] {-r * 0.2, -r * 0.62, -la * lerp(1.4, 0.5, k)},
                    // Her own ship, wherever in the group she is.
                    new double[] {f.own() * pose.right() - f.centre()[0], f.own() * pose.up() - f.centre()[1],
                        f.own() * (pose.along() + 0.7) - f.centre()[2]}, -0.2);
            case 4 -> new Shot(new double[] {r * 0.1, r * 0.55, g * 1.4 + la * lerp(1, 2.6, k)}, c, 0.16);
            default -> new Shot(new double[] {-r * 0.36, r * 0.3, -g * 1.5 - la * 1.4},
                    new double[] {0, 0, la * 2.6}, 0);
        };
        double off = Math.hypot(s.eye()[0], s.eye()[1]);
        if (off > r * 0.8) {
            s.eye()[0] *= r * 0.8 / off;
            s.eye()[1] *= r * 0.8 / off;
        }
        return about(f.centre(), s);
    }

    /**
     * Going by Riptide: from her port quarter, past her to the water she dives into.
     *
     * @param k seconds from the jump
     * @param la her length
     * @return the shot
     */
    public static Shot riptideLeaving(double k, double la) {
        return riptideLeaving(k, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot riptideLeaving(double k, Flock f) {
        double la = f.la();
        double g = f.g();
        double e = WarpMotion.ease(-6, 2, k);
        return about(f.origin(), new Shot(
                new double[] {-g * lerp(2.5, 2.1, e) - la * 0.9, g * lerp(0.7, 1, e) + la * 0.3,
            -la * lerp(1.4, 0.9, e) - g * 0.3}, new double[] {0, 0, la * lerp(0.2, 0.95, WarpMotion.ease(-4, -0.5, k))},
                0.05));
    }

    /**
     * Coming up out of the water, then round her as it lets her go.
     *
     * @param q seconds from the drop-out
     * @param la her length
     * @return the shot
     */
    public static Shot riptideArriving(double q, double la) {
        return riptideArriving(q, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot riptideArriving(double q, Flock f) {
        double la = f.la();
        double g = f.g() * 1.45;
        double k = WarpMotion.ease(1.4, 7, q);
        double a = lerp(1.35, 2.5, k);
        double r = g * lerp(3.1, 2.3, k) + la * 0.8;
        return about(f.centre(), new Shot(
                new double[] {Math.sin(a) * r, g * lerp(0.4, 0.55, k), Math.cos(a) * r}, new double[3],
                0.06 - 0.1 * k));
    }

    /**
     * Under way by Riptide on a trip long enough for the stream: the Movie's angles on it, the first three timed from
     * the jump, the last from the drop-out, and the two between them again and again on a longer trip.
     *
     * @param gone seconds since the jump
     * @param left seconds to the drop-out
     * @param pose where she is about her place
     * @param la her length
     * @return the shot, or null on a trip with no stream
     */
    public static Shot stream(double gone, double left, RiptideMotion.Pose pose, double la) {
        return stream(gone, left, pose, Flock.alone(la));
    }

    /** As above, with every ship of her group in the picture. */
    public static Shot stream(double gone, double left, RiptideMotion.Pose pose, Flock f) {
        double la = f.la();
        double trip = gone + left;
        if (!(trip >= RiptideMotion.STREAM_TRIP_SECONDS)) {
            return null;
        }
        double slower = Math.max(1, 31 / trip);
        double in = 6 + gone * slower;
        double out = 37 - left * slower;
        double t = out >= 26.4 ? out : in < 26.4 ? in : 18.8 + (in - 18.8) % 7.6;
        double g = f.g();
        double[] c = new double[3];
        if (t < 11.6) {
            return about(f.centre(), new Shot(
                    new double[] {g * 2.2, g * 0.4, lerp(g * 1.1, -g * 0.2, (t - 6) / 5.6)}, c, 0.05));
        }
        if (t < 18.8) {
            double k = (t - 11.6) / 7.2;
            return about(f.centre(), new Shot(new double[] {g * lerp(0.9, 0.25, k), g * lerp(1.5, 1.15, k) + la * 0.5,
                -g * lerp(1.9, 1.5, k) - la * 0.9}, new double[] {0, 0, la * 0.5}, -0.08));
        }
        if (t < 23) {
            double k = (t - 18.8) / 4.2;
            return about(f.centre(), new Shot(
                    new double[] {-g * 0.95, g * 0.1, g * lerp(2.1, 1.5, k) + la * 0.5}, c, 0.1));
        }
        if (t < 26.4) {
            double k = (t - 23) / 3.4;
            double own = f.own();
            double x = own * pose.right();
            double y = own * pose.up();
            double z = own * pose.along();
            return new Shot(new double[] {x + own * 0.95, y + own * lerp(-0.4, 0.2, k), z + own * lerp(1.2, 0.5, k)},
                    new double[] {x, y, z - own * 0.1}, -0.1);
        }
        double k = WarpMotion.ease(26.4, 33.5, t);
        return about(f.centre(), new Shot(new double[] {-g * lerp(0.3, 1.1, k), g * lerp(1, 0.8, k) + la * 0.5,
            -g * lerp(1.6, 2.3, k) - la * 0.9}, new double[] {0, 0, la * 0.6}, 0.06));
    }

    private static double lerp(double a, double b, double k) {
        return a + (b - a) * k;
    }
}
