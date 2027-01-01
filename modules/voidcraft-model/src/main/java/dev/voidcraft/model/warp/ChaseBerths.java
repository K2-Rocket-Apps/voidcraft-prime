package dev.voidcraft.model.warp;

/**
 * Where each ship that breaks into another's warp comes in, how long after the first, and where she then flies: the
 * Movie's own numbers ({@code movie.js}: {@code OFF}, {@code GO}, {@code INTO}, {@code REST}, {@code stageInv} and
 * {@code stageJoin}). The server puts her there and the client draws her there, both from here, so that the two never
 * differ. Pure; every place is in metres on the chased ship's axes from her middle: to starboard, up, toward her bow.
 *
 * <p>There are five berths. By the ordinary warp: her starboard quarter, above her, below her, her port quarter, and
 * astern. By Transwarp and Riptide they lie round the inside of the tunnel or the stream.
 */
public final class ChaseBerths {

    /** How many the Movie has room for at once. */
    public static final int MOST = 5;
    /** How long before the first tear the picture of a chase begins, ticks: the Movie's 17 s, when there is time. */
    public static final int APPROACH_TICKS = 340;
    /**
     * The shortest approach the picture is told, ticks: the film's last 6 s. Its clock runs on seconds before the
     * tear, so an approach told at 6 s starts the film at -6: she is close astern (the Movie's 11 s of its 17),
     * touches at 13, and leans on the wall from 4 s before her tear (the last of five 4.9 s before,
     * {@code BreachFilm.push}); a Riptide's stream reaches out 1.7 s before. Longer than the 5 s a tear is locked
     * ahead, so it is told before it is locked.
     */
    public static final int APPROACH_FLOOR_TICKS = 120;
    /** The least room between two hulls' boxes in one bubble, metres. */
    public static final double ROOM = 8;
    /**
     * How long the break-in film leads a guest after her own tear, ticks: its drift ends about 7.3 s after it (the
     * client's {@code ChaseRoad}: IN, then 2 s and her beat). From then she flies inside the bubble herself (the
     * master plan's section 9, step 5).
     */
    public static final long LED_TICKS = 160;

    private static final double[] BEATS = {0, 0.45, 0.8, 1.2, 1.55};
    private static final double[][] WALL = {{0.62, 0.30, -0.72}, {0.05, 0.85, -0.50}, {0.30, -0.75, -0.60},
        {-0.75, 0.35, -0.55}, {-0.35, -0.30, -0.90}};
    /** Degrees round the lane from starboard, over the top: where each comes to the stream. */
    private static final double[] INTO = {30, -38, 102, 164, 214};
    /** Degrees likewise: where each flies inside. */
    private static final double[] REST = {24, 156, -32, 208, 92};
    private static final double[] ALONG = {0.10, -0.16, 0.02, 0.26, -0.42};
    private static final double[] MEET = {0.55, 0.2, 0.95, 0.4, 1.2};
    /** What the Movie takes for the degrees of a radian. */
    private static final double DEGREES = 57.3;
    private static final int[][] BY_SIDE = {{0, 3, 4}, {1, 3, 4}, {2, 4, 3}};

    private ChaseBerths() {
    }

    /**
     * ADR-0187 D20: how long the approach told to the films is.
     *
     * @param room the ticks between now and the last tick the first may tear on and still leave her arrival its
     *     time
     * @return {@link #APPROACH_TICKS} when the lane has them, else the room, never under {@link #APPROACH_FLOOR_TICKS}
     */
    public static int approach(long room) {
        return (int) Math.max(APPROACH_FLOOR_TICKS, Math.min(APPROACH_TICKS, room));
    }

    /**
     * @param side the side she ordered: 0 behind, 1 above, 2 below
     * @param rank how many already came in on that side
     * @return her berth, 0 to 4
     */
    public static int of(int side, int rank) {
        int[] berths = BY_SIDE[Math.floorMod(side, BY_SIDE.length)];
        return berths[Math.min(Math.max(0, rank), berths.length - 1)];
    }

    /**
     * How long after the first of those who break in together this one does.
     *
     * @param kind the way they fly
     * @param order her turn among them, from 0
     * @return ticks
     */
    public static int beat(Warp.Kind kind, int order) {
        return (int) Math.round(delay(kind, order) * 20);
    }

    /** @return {@link #beat} in seconds, as the Movie has it */
    public static double delay(Warp.Kind kind, int order) {
        double way = switch (kind) {
            case NORMAL -> 1;
            case TRANSWARP -> 0.8;
            case RIPTIDE -> 1.2;
        };
        return BEATS[Math.max(0, Math.min(MOST - 1, order))] * way;
    }

    /**
     * @param size breadth, height and length, metres
     * @return the length the Movie takes a ship for: her longest side, a broad or a tall ship counted longer
     */
    public static double length(double[] size) {
        return Math.max(size[2], Math.max(size[0] * 1.3, size[1] * 1.7));
    }

    /** @return the length of the chased ship as the Movie stages a chase: never less than 90 m, nor than a third more
     * than hers who comes */
    public static double stage(double[] host, double guest) {
        return Math.max(90, Math.max(Math.max(host[0], Math.max(host[1], host[2])), guest * 1.3));
    }

    private static double[] unit(double[] v) {
        double l = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        return new double[] {v[0] / l, v[1] / l, v[2] / l};
    }

    /** @return the way from the chased ship to where a berth's ship goes for the bubble's wall, unit */
    public static double[] toward(int berth) {
        return unit(WALL[Math.floorMod(berth, MOST)]);
    }

    /**
     * @param kind Transwarp, whose ships all come by one hole, or Riptide
     * @return which way round the lane a berth's ship comes in, radians from starboard over the top
     */
    public static double round(Warp.Kind kind, int berth) {
        return INTO[kind == Warp.Kind.TRANSWARP ? 0 : Math.floorMod(berth, MOST)] / DEGREES;
    }

    /**
     * The bubble round the chased ship, wide enough for those who come: half its breadth, height and length.
     *
     * @param host the chased ship's breadth, height and length, metres
     * @param guest the longest of those who come ({@link #length})
     * @param together how many come
     * @return its radii, metres
     */
    public static double[] bubble(double[] host, double guest, int together) {
        double stage = stage(host, guest);
        double big = together > 3 ? 1.28 : together > 1 ? 1.15 : 1;
        return new double[] {(host[0] * 0.5 + guest * 1.3 + stage * 0.1) * big,
            Math.max(host[1] * 0.5 + guest * 0.7, stage * 0.46) * big,
            (stage * 0.5 + guest * 1.05 + stage * 0.18) * big};
    }

    /**
     * The tunnel or the stream round the chased ship.
     *
     * @param host the chased ship's breadth, height and length, metres
     * @param guest the longest of those who come
     * @param together how many come
     * @return its radius, metres
     */
    public static double round(double[] host, double guest, int together) {
        double half = Math.max(host[0], host[1]) / 2;
        return Math.max(half + guest * (together > 3 ? 2 : 1.75), Math.max(host[2] * 0.3, guest * 2.3));
    }

    /**
     * Where a ship comes through.
     *
     * @param kind the way they fly
     * @param berth her berth
     * @param host the chased ship's breadth, height and length, metres
     * @param guest the longest of those who come
     * @param together how many come
     * @param size her own breadth, height and length
     * @return the place: on the bubble's wall; in the wall of the tunnel, one hole for all of them; or at the skin of
     *     the stream
     */
    public static double[] hole(Warp.Kind kind, int berth, double[] host, double guest, int together,
            double[] size) {
        int n = Math.floorMod(berth, MOST);
        double round = round(host, guest, together);
        switch (kind) {
            case TRANSWARP -> {
                double a = round(kind, n);
                return new double[] {Math.cos(a) * round, Math.sin(a) * round, -(round * 1.12 + host[2] * 0.12)};
            }
            case RIPTIDE -> {
                double a = round(kind, n);
                double own = length(size);
                double off = round * 0.9 + Math.max(size[0] * 0.5 + own * 0.2, size[1] * 0.5 + own * 0.22) * 0.62;
                return new double[] {Math.cos(a) * off, Math.sin(a) * off, -round * MEET[n] - host[2] * 0.06};
            }
            default -> {
                double[] d = unit(WALL[n]);
                double[] r = bubble(host, guest, together);
                return new double[] {d[0] * r[0], d[1] * r[1], d[2] * r[2]};
            }
        }
    }

    /**
     * Where she flies once she is in, before anybody else in the bubble is made room for.
     *
     * @param kind the way they fly
     * @param berth her berth
     * @param host the chased ship's breadth, height and length, metres
     * @param guest the longest of those who come
     * @param together how many come
     * @return the middle of her place
     */
    public static double[] rest(Warp.Kind kind, int berth, double[] host, double guest, int together) {
        int n = Math.floorMod(berth, MOST);
        if (kind != Warp.Kind.NORMAL) {
            double half = Math.max(host[0], host[1]) / 2;
            double out = (half + round(host, guest, together)) / 2;
            double a = REST[n] / DEGREES;
            return new double[] {Math.cos(a) * out, Math.sin(a) * out * 0.94,
                ALONG[n] * stage(host, guest) * (together > 1 ? 1 : 1.6)};
        }
        double[] r = bubble(host, guest, together);
        double beam = host[0] / 2;
        double side = Math.max(Math.min(r[0] * 0.56, beam + guest), beam + guest * 0.62);
        double high = Math.max(r[1] * 0.56, host[1] / 2 + guest * 0.36);
        return switch (n) {
            case 1 -> new double[] {r[0] * 0.4, high, -r[2] * 0.46};
            case 2 -> new double[] {r[0] * 0.2, -high, r[2] * 0.02};
            case 3 -> new double[] {-side, r[1] * 0.1, -r[2] * 0.12};
            case 4 -> new double[] {-r[0] * 0.12, r[1] * 0.12, -Math.max(r[2] * 0.7, host[2] / 2 + guest * 0.8)};
            default -> new double[] {side, r[1] * 0.2, -r[2] * 0.3};
        };
    }

    /**
     * Moves a place straight out from the chased ship until her box, {@link #ROOM} round it, meets nobody's.
     *
     * @param place where she would fly
     * @param size her breadth, height and length, metres
     * @param others everybody already in the bubble, the chased ship too: middle, then breadth, height and length
     * @return the place, or the nearest one further out on the same line that is clear
     */
    public static double[] clear(double[] place, double[] size, Iterable<double[][]> others) {
        double[] at = place.clone();
        double off = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        double[] out = off < 1e-6 ? new double[] {1, 0, 0} : new double[] {at[0] / off, at[1] / off, at[2] / off};
        for (int step = 0; step < 4096 && meets(at, size, others); step++) {
            for (int a = 0; a < 3; a++) {
                at[a] += out[a] * 2;
            }
        }
        return at;
    }

    private static boolean meets(double[] at, double[] size, Iterable<double[][]> others) {
        for (double[][] other : others) {
            boolean apart = false;
            for (int a = 0; a < 3; a++) {
                apart |= Math.abs(at[a] - other[0][a]) >= (size[a] + other[1][a]) / 2 + ROOM;
            }
            if (!apart) {
                return true;
            }
        }
        return false;
    }
}
