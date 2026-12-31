package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.WarpMotion.bump;
import static dev.voidcraft.client.warp.WarpMotion.ease;
import static dev.voidcraft.client.warp.WarpMotion.wob;

/**
 * How the bridge demo Movie takes a ship by Riptide ({@code movie.js}, kind {@code 'm'}), as pure functions of a clock.
 * Light wraps tight round her hull and streams off astern; space ahead lies like still water and she dives into it.
 * Under way she trails her light like a comet; on a long trip it grows into a stream that carries her, and lets her go
 * again before the end. She comes up through the water behind the place she comes to, and it lets go of her.
 *
 * <p>Distances are in her own lengths ({@link WarpMotion#shipLength}) from where she really is, {@code along} toward
 * her bow. The Movie's ship and its water glide on together, which here is standing still together. Clocks are seconds
 * from the jump or from the drop-out.
 */
public final class RiptideMotion {

    /** How long before the jump the light begins to wrap round her: the server's spin-up for this kind of warp. */
    public static final double SPIN_UP_SECONDS = 3.1;
    /** How long after the jump her crew are under way. */
    public static final double CUT_SECONDS = 0.05;
    /** How long after the jump the water she dived into is still to be seen. */
    public static final double DEPARTURE_SECONDS = 2;
    /** How long the arrival goes on after the drop-out. */
    public static final double ARRIVAL_SECONDS = 3.4;
    /** How long before the drop-out the water behind her place begins to rise. */
    public static final double OPENING_SECONDS = 1.2;
    /** How long before the drop-out she breaks the water: an arrival not yet seen waits just short of it. */
    public static final double BURST_SECONDS = 0.3;
    /** The water ahead of her as she goes. */
    public static final double WATER_AHEAD = 1.6;
    /** The water behind the place she comes to. */
    public static final double WATER_BEHIND = -1.3;
    /** Trips shorter than this have no stream: it would be gone before it was seen. */
    public static final double STREAM_TRIP_SECONDS = 20;
    /** The Movie's trip, which the stream's times are told in. */
    private static final double MOVIE_TRIP = 31;

    private RiptideMotion() {
    }

    /**
     * How she is drawn.
     *
     * @param along toward her bow, her lengths
     * @param right to her right, her lengths
     * @param up her own up, her lengths
     * @param stretch how long she is drawn, 1 her own length
     * @param visible whether she is drawn at all
     * @param roll her roll about her bow, radians
     * @param light how much of the light round her there is, 0 to 1
     * @param reveal how far back from her bow it has come, 0 to 1
     * @param engines how bright her engines are, 1 at rest
     */
    public record Pose(double along, double right, double up, double stretch, boolean visible, double roll,
            double light, double reveal, double engines) {
    }

    /**
     * Going in: the light wraps round her, then she dives.
     *
     * @param k seconds from the jump
     * @param t the clock
     * @param sway how much of her slow drift she has, 1 the Movie's
     * @param calm reduced motion: she goes straight in, without the stretch or the drift
     * @return her pose
     */
    public static Pose departure(double k, double t, double sway, boolean calm) {
        double s = calm ? 0 : sway * ease(-SPIN_UP_SECONDS, -2, k);
        double u = Math.max(0, k + 1);
        double dive = WATER_AHEAD * (u * u * u * 0.6 + u * 0.4 * ease(-1, -0.2, k));
        return new Pose(wob(t * 0.45, 3) * 0.05 * s + dive, wob(t * 0.7, 1) * 0.03 * s, wob(t * 0.6, 2) * 0.04 * s,
                calm ? 1 : 1 + 0.3 * ease(-0.7, 0.1, k), k < 0.45, 0.05 * wob(t, 5) * s,
                ease(-3, -1.3, k) * (1 - ease(-0.35, -0.02, k)), ease(-3.1, -1.2, k), 1 + 0.9 * ease(-3, 0, k));
    }

    /**
     * Coming out: she comes up through the water behind her place, long, and slows into it.
     *
     * @param q seconds from the drop-out
     * @param t the clock
     * @param sway how much of her slow drift she has, 1 the Movie's
     * @param calm reduced motion: she is simply there
     * @return her pose
     */
    public static Pose arrival(double q, double t, double sway, boolean calm) {
        boolean up = q > -BURST_SECONDS;
        double engines = 1 + Math.exp(-Math.max(0, q));
        if (calm) {
            return new Pose(0, 0, 0, 1, up, 0, 0, 1, engines);
        }
        double left = 1 - ease(ARRIVAL_SECONDS - 1.4, ARRIVAL_SECONDS - 0.1, q);
        double s = sway * left;
        double back = Math.exp(-Math.max(0, q + BURST_SECONDS) * 1.7) * left;
        return new Pose(-2.3 * back + wob(t * 0.45, 3) * 0.05 * s, wob(t * 0.7, 1) * 0.03 * s,
                wob(t * 0.6, 2) * 0.04 * s, 1 + 0.25 * back, up, 0.05 * wob(t, 5) * s, 0, 1, engines);
    }

    /**
     * Under way, from outside her: she catches up with the camera long and fast, then rides, drifting.
     *
     * @param gone seconds since the jump
     * @param t the clock
     * @param stream how far her light has become the stream, 0 to 1
     * @param sway how much of her drift she has, 1 the Movie's
     * @param calm reduced motion: she holds still
     * @return her pose
     */
    public static Pose underWay(double gone, double t, double stream, double sway, boolean calm) {
        double light = 1 - 0.9 * stream;
        if (calm) {
            return new Pose(0, 0, 0, 1, true, 0, light, 1, 1);
        }
        double x = Math.max(0, gone);
        double s = 1.3 * sway;
        return new Pose(wob(t * 0.45, 3) * 0.05 * s - 7 * Math.exp(-x * 2.6), wob(t * 0.7, 1) * 0.03 * s,
                wob(t * 0.6, 2) * 0.04 * s, 1 + 2.5 * Math.exp(-x * 4), gone > 0, 0.05 * wob(t, 5) * sway, light, 1, 1);
    }

    /** @return how far ahead of her crew's eyes something {@code along} her place is while she is posed so */
    public static double fromBridge(double along, Pose pose) {
        return along - pose.along() + WarpMotion.BRIDGE_BACK;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The water

    /**
     * One water and its splash.
     *
     * @param along where, her lengths from her place
     * @param size one of its units, in her lengths
     * @param clock its own seconds: she breaks it at 0
     * @param out whether she comes up out of it, rather than dives in
     * @param sheet how strong the sheet is, 0 for none
     * @param crown how strong the crown is
     * @param neck how strong the neck of water behind her is
     * @param drops how strong the droplets are
     */
    public record Water(double along, double size, double clock, boolean out, double sheet, double crown, double neck,
            double drops) {
    }

    /**
     * @param k seconds from the jump
     * @param aboard whether her crew are looking, for whom the Movie draws it stronger
     * @return the water she dives into, or null
     */
    public static Water wayIn(double k, boolean aboard) {
        if (!(k > -2.6 && k < DEPARTURE_SECONDS)) {
            return null;
        }
        double all = 1 - ease(1.6, 2, k);
        return new Water(WATER_AHEAD, 1, k, false,
                (aboard ? 1.9 : 1) * ease(-2.4, -1.1, k) * (1 - ease(1.25, 2, k)) * all,
                k > 0 ? all * (1 - ease(1.1, 1.9, k)) : 0, 0, k > 0 ? all : 0);
    }

    /**
     * @param q seconds from the drop-out
     * @return the water she comes up out of, or null
     */
    public static Water wayOut(double q) {
        if (!(q > -OPENING_SECONDS && q < ARRIVAL_SECONDS)) {
            return null;
        }
        double all = 1 - ease(2.4, 3.2, q);
        return new Water(WATER_BEHIND, 1, q, true, ease(-1.1, -0.4, q) * (1 - ease(1.9, 3, q)) * all,
                q > 0 ? 0.75 * all * (1 - ease(1.1, 1.9, q)) : 0, q > 0 ? all * (1 - ease(0.95, 1.25, q)) : 0,
                q > 0 ? all : 0);
    }

    /**
     * The splash her crew see rush past them just after they are through: it stands ahead of them and faces them.
     *
     * @param k seconds from the jump
     * @return the splash, {@code along} from her place, or null
     */
    public static Water through(double k) {
        if (!(k >= CUT_SECONDS && k < 2)) {
            return null;
        }
        double all = 1 - ease(1.1, 1.9, k);
        double q = k + 0.12;
        return new Water(1.25 - 0.25 * k, 0.62, q, true, 0, 0.75 * all * (1 - ease(1.1, 1.9, q)), 0, all);
    }

    /**
     * One droplet of the splash: where it was a moment ago and where it is, in the water's units (x, y across it, z
     * along her bow), and how bright.
     *
     * @param from its tail
     * @param to its head
     * @param width how wide it is, in the water's units
     * @param cold how blue it is, 0 amber to 1 blue
     * @param bright how bright
     */
    public record Drop(double[] from, double[] to, double width, double cold, double bright) {
    }

    /** How many droplets a splash throws. */
    public static final int DROPS = 150;

    /**
     * @param i which droplet, 0 to {@link #DROPS}
     * @param water the water it was thrown from
     * @return it now, or null when it is not in the air
     */
    public static Drop drop(int i, Water water) {
        double angle = chance(i, 0) * 2 * Math.PI;
        double fast = chance(i, 1);
        double far = chance(i, 2);
        double late = chance(i, 3);
        double q = water.clock() - (water.out() ? 0.02 + 0.8 * late * late : 0.08 + 0.30 * late);
        double life = 1.15 + 0.9 * far;
        if (q <= 0 || q > life) {
            return null;
        }
        return new Drop(thrown(angle, fast, far, Math.max(0, q - 0.16 - 0.10 * q), water.out()),
                thrown(angle, fast, far, q, water.out()), 0.011 + 0.020 * far * late, chance(i + 1, 1),
                1.5 * (1 - q / life) * water.drops());
    }

    private static double[] thrown(double angle, double fast, double far, double x, boolean out) {
        double e = 1 - Math.exp(-x * 2.1);
        double v = (1.5 + 2.7 * fast) * e * 0.62;
        double r = (0.5 + 1.5 * far) * e;
        return out ? new double[] {Math.cos(angle) * (0.35 + r * 0.75), Math.sin(angle) * (0.35 + r * 0.75),
            0.9 * fast + v * (0.5 + 0.9 * fast)}
                : new double[] {Math.cos(angle) * (0.65 + r), Math.sin(angle) * (0.65 + r), -v};
    }

    private static double chance(int i, int which) {
        double x = Math.sin(i * 91.7 + which * 37.3) * 43758.5453;
        return x - Math.floor(x);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The stream

    /**
     * What her light has grown into on the way.
     *
     * @param trail the long amber trail it becomes first, 0 to 1
     * @param stream the stream that carries her, 0 to 1
     * @param join the light of the moment it closes round her, 0 to 1
     */
    public record Stream(double trail, double stream, double join) {
        /** None of it. */
        public static final Stream NONE = new Stream(0, 0, 0);
    }

    /**
     * @param gone seconds since the jump
     * @param left seconds to the drop-out, NaN when unknown
     * @return the trail and the stream now: told from the jump at its start and from the drop-out at its end, and
     *     faster on a trip shorter than the Movie's
     */
    public static Stream stream(double gone, double left) {
        double trip = gone + left;
        if (!(trip >= STREAM_TRIP_SECONDS) || gone < 0 || left < 0) {
            return Stream.NONE;
        }
        double slower = Math.max(1, MOVIE_TRIP / trip);
        double in = gone * slower;
        double out = -left * slower;
        return new Stream(ease(3.2, 6, in) * (1 - ease(-5, -2.4, out)),
                ease(8.6, 11.8, in) * (1 - ease(-9.8, -6.4, out)),
                bump(in, 9.4, 10.8, 10.9, 13));
    }

    /** How long the sound of the stream closing round her builds before it does. */
    public static final double STREAM_RISE_SECONDS = 4.3;

    /**
     * @param trip how long the whole trip is, seconds
     * @return seconds after the jump the stream has closed round her, NaN on a trip with none
     */
    public static double closes(double trip) {
        return trip >= STREAM_TRIP_SECONDS ? 10.8 / Math.max(1, MOVIE_TRIP / trip) : Double.NaN;
    }

    /**
     * @param trip how long the whole trip is, seconds
     * @return seconds before the drop-out the stream lets her go, NaN on a trip with none
     */
    public static double opens(double trip) {
        return trip >= STREAM_TRIP_SECONDS ? 9 / Math.max(1, MOVIE_TRIP / trip) : Double.NaN;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What her crew see and feel

    /**
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, NaN when none is near
     * @return the flash of the jump, and of the way out, 0 to 1
     */
    public static double flash(double k, double q) {
        return Math.max(k > CUT_SECONDS ? 0.8 * Math.exp(-k * 4) : 0, q > 0 ? 0.9 * Math.exp(-q * 4) : 0);
    }

    /**
     * How much light falls into the room.
     *
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, NaN when none is near
     * @param join the stream closing round her, 0 to 1
     * @param dim reduced flash
     * @return 0 to 1.6
     */
    public static double room(double k, double q, double join, boolean dim) {
        double light = Math.max(k >= 0 && k < 1 ? 1.6 * Math.exp(-k * 4) : 0, q >= 0 ? 1.4 * Math.exp(-q * 3) : 0);
        return Math.max(light * (dim ? 0.24 : 1), join * 0.6);
    }

    /**
     * The Movie's shake aboard: a short one as she goes under and as she comes up.
     *
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, negative while still under way, NaN when unknown
     * @return how hard she shakes
     */
    public static double shake(double k, double q) {
        double s = 0;
        if (!Double.isNaN(k)) {
            s += bump(k, -1.2, -0.05, 0.2, 1.3) * 0.8 + 1.7 * rattle(k);
        }
        if (!Double.isNaN(q)) {
            s += bump(q, -0.3, 0, 0.2, 1.1) * 0.7 + 1.7 * rattle(q);
        }
        return s;
    }

    /** @return how hard the water's slap hits anyone near, {@code q} seconds after it */
    public static double rattle(double q) {
        return q < 0 ? 0 : 0.5 * Math.exp(-q * 1.8);
    }

    /** @return how far the picture is bent along the ring that runs out over it, {@code q} seconds after the dive */
    public static double ripple(double q) {
        return q < 0 ? 0 : 0.075 * Math.exp(-q * 1.1);
    }
}
