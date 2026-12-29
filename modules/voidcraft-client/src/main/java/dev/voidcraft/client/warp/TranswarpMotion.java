package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.WarpMotion.bump;
import static dev.voidcraft.client.warp.WarpMotion.ease;
import static dev.voidcraft.client.warp.WarpMotion.wob;

/**
 * How the bridge demo Movie takes a ship into transwarp and out of it ({@code movie.js}, kind {@code 't'}), as pure
 * functions of a clock. Space is made of blocks: it cracks ahead of her, blocks break off and are dragged down a hole,
 * she is pulled in after them, twisting and stretching, and the blocks fly back and slot in behind her. A tunnel
 * carries her. Coming out, a hole is blown open behind the place she comes to, she is thrown out of it, and it is
 * filled again.
 *
 * <p>Distances are in her own lengths ({@link WarpMotion#shipLength}, the Movie's {@code La}) from where she really is,
 * {@code along} toward her bow. The Movie's ship is already gliding when its clock starts and still gliding when it
 * ends; a ship here starts and ends at rest, so her glide is eased in and out and both holes are moved by as much: she
 * is always as far from them as in the Movie. Clocks are seconds: the departure's from the jump (negative through the
 * 3.4 s spin-up), the arrival's from the drop-out.
 */
public final class TranswarpMotion {

    /** How long before the jump space begins to crack: the server's spin-up for this kind of warp. */
    public static final double SPIN_UP_SECONDS = 3.4;
    /** How long after the jump her crew are in the tunnel; the Movie cuts to it, inside the flash. */
    public static final double CUT_SECONDS = 0.12;
    /** How long after the jump the way in is still to be seen: the hole closing and the light running out from it. */
    public static final double DEPARTURE_SECONDS = 3.2;
    /** How long the arrival goes on after the drop-out: the way out closing behind her. */
    public static final double ARRIVAL_SECONDS = 4.8;
    /** How long before the drop-out the way out begins to crack, seen from outside. */
    public static final double OPENING_SECONDS = 2.25;
    /** How long before the drop-out the way out bursts open: an arrival not yet seen waits just short of it. */
    public static final double BURST_SECONDS = 0.7;

    private static final double GLIDE_IN = 0.42;
    private static final double GLIDE_OUT = 0.45;
    /** The Movie's hole is 3.6 lengths ahead of where she is at the jump. */
    public static final double HOLE_AHEAD = 3.6 + GLIDE_IN * (SPIN_UP_SECONDS - 0.5);
    /** The way out, behind where she comes to rest. */
    public static final double HOLE_BEHIND = -3.8 - GLIDE_OUT;
    /** The hole's radius as it is drawn. */
    public static final double HOLE_RADIUS = 1.2 * 1.05;
    /** The tunnel's radius round one ship. */
    public static final double TUNNEL_RADIUS = 1.9;
    /** How far behind her middle the Movie's bridge looks out from. */
    static final double BRIDGE_BACK = WarpMotion.BRIDGE_BACK;
    /** The pull begins this long before the jump and lasts this long. */
    private static final double PULL_AT = -1.05;
    private static final double PULL_SECONDS = 1.2;
    private static final double SHUT_AT = 0.4;
    private static final double OUT_AT = -0.35;
    private static final double BACK_AT = 2.2;

    private TranswarpMotion() {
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
     * @param pull how far the hole has her, 0 to 1
     * @param engines how bright her engines are, 1 at rest
     */
    public record Pose(double along, double right, double up, double stretch, boolean visible, double roll,
            double pull, double engines) {
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double lerp(double a, double b, double k) {
        return a + (b - a) * k;
    }

    /** Her glide toward the hole, from rest. */
    private static double glideIn(double k) {
        double u = k + SPIN_UP_SECONDS;
        return u <= 0 ? 0 : u < 1 ? GLIDE_IN * u * u / 2 : GLIDE_IN * (u - 0.5);
    }

    /**
     * Going in: she glides at the hole, then it has her. She is drawn to its middle, twisting faster and faster and
     * stretching, and is gone through it 0.15 s after the jump.
     *
     * @param k seconds from the jump
     * @param t the clock
     * @param sway how much of her slow drift she has, 1 the Movie's
     * @param calm reduced motion: she goes straight in, without the twist, the stretch or the drift
     * @return her pose
     */
    public static Pose departure(double k, double t, double sway, boolean calm) {
        double s = calm ? 0 : sway * ease(-SPIN_UP_SECONDS, -2, k);
        double x = clamp((k - PULL_AT) / PULL_SECONDS);
        double e = x * x * x;
        double twist = calm ? 0 : 4 * x * x;
        double c = Math.cos(twist);
        double n = Math.sin(twist);
        double right = wob(t * 0.7, 1) * 0.03 * s;
        double up = wob(t * 0.6, 2) * 0.04 * s;
        double squeeze = 1 - 0.92 * e;
        double along = lerp(glideIn(k) + wob(t * 0.45, 3) * 0.05 * s, HOLE_AHEAD + 1.6, e)
                + 0.5 * ease(-1.6, 0, k - PULL_AT) * (1 - x);
        return new Pose(along, (right * c - up * n) * squeeze, (right * n + up * c) * squeeze,
                calm ? 1 : 1 + 1.3 * x * x, x < 1, 0.05 * wob(t, 5) * s + 0.8 * twist, x, 1 + x);
    }

    /**
     * Coming out: she is thrown out of the hole behind her place, long and rolling, and slows into it.
     *
     * @param q seconds from the drop-out
     * @param t the clock
     * @param sway how much of her slow drift she has, 1 the Movie's
     * @param calm reduced motion: she is simply there
     * @return her pose
     */
    public static Pose arrival(double q, double t, double sway, boolean calm) {
        double x = Math.max(0, q);
        double engines = 1 + 2 * Math.exp(-x * 1.5);
        if (calm) {
            return new Pose(0, 0, 0, 1, q > 0, 0, 0, engines);
        }
        double left = 1 - ease(ARRIVAL_SECONDS - 1.4, ARRIVAL_SECONDS - 0.1, x);
        double s = sway * left;
        double side = 1 - Math.exp(-x * 1.25);
        double along = lerp(HOLE_BEHIND - 0.9, -GLIDE_OUT * Math.exp(-x / 1.5) + wob(t * 0.45, 3) * 0.05 * s,
                1 - Math.exp(-x * 1.55)) * left;
        return new Pose(along, wob(t * 0.7, 1) * 0.03 * s * side, wob(t * 0.6, 2) * 0.04 * s * side,
                1 + 1.6 * Math.exp(-x * 4), q > 0, 0.05 * wob(t, 5) * s + 2.6 * Math.exp(-x * 1.25) * left, 0, engines);
    }

    /**
     * In the tunnel, from outside her: a little longer than herself, drifting half as much again, rolling slowly.
     *
     * @param t the clock
     * @param sway how much of her drift and roll she has, 1 the Movie's
     * @param calm reduced motion: she holds still
     * @return her pose
     */
    public static Pose underWay(double t, double sway, boolean calm) {
        double s = calm ? 0 : sway;
        return new Pose(wob(t * 0.45, 3) * 0.075 * s, wob(t * 0.7, 1) * 0.045 * s, wob(t * 0.6, 2) * 0.06 * s,
                1.12, true, (0.35 * Math.sin(t * 0.5) + 0.1 * wob(t * 1.6, 0)) * s, 0, 1.5);
    }

    /**
     * How far her crew's view of everything outside is rolled as she twists in, rides and is thrown out: her own roll,
     * as much of it as the Movie's bridge shows.
     *
     * @param pose how she is drawn
     * @param tunnel whether she is in the tunnel
     * @return radians
     */
    public static double bridgeRoll(Pose pose, boolean tunnel) {
        return Math.max(-0.9, Math.min(0.9, pose.roll())) * (tunnel ? 0.55 : 0.8);
    }

    /** @return how far ahead of her crew's eyes something {@code along} her place is while she is posed so */
    public static double fromBridge(double along, Pose pose) {
        return along - pose.along() + BRIDGE_BACK;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The two holes

    /**
     * One hole as it is now.
     *
     * @param open how far it is open: blocks nearer its middle than this are gone, 0 to 1
     * @param seams how far the blocks round it are lit at their seams, 0 to 1
     * @param square how far the square of light running out over the blocks has got, 0 when there is none
     */
    public record Hole(double open, double seams, double square) {
        /** @return whether any of it is to be seen */
        public boolean seen() {
            return open > 0.01 || seams > 0.01 || square > 0.01;
        }
    }

    /**
     * @param k seconds from the jump
     * @return the way in: cracking, open, and shut behind her
     */
    public static Hole wayIn(double k) {
        double z = k - SHUT_AT;
        return new Hole(ease(0.35 - SPIN_UP_SECONDS, 2 - SPIN_UP_SECONDS, k) * (1 - ease(0, 0.75, z)),
                ease(-SPIN_UP_SECONDS, 1.2 - SPIN_UP_SECONDS, k) * (1 - ease(0.5, 1, z)),
                z > 0.7 ? (z - 0.7) * 3.1 : 0);
    }

    /**
     * @param q seconds from the drop-out
     * @return the way out: cracking, burst open, and shut behind her
     */
    public static Hole wayOut(double q) {
        double b = q - OUT_AT;
        double z = q - BACK_AT;
        return new Hole(ease(-0.35, 0.12, b) * (1 - ease(0, 0.75, z)), ease(-1.9, -0.3, b) * (1 - ease(0.4, 0.9, z)),
                z > 0.7 ? (z - 0.7) * 3.1 : b > 0 && b < 1.2 ? b * 3.4 : 0);
    }

    /** What a run of blocks does. */
    public enum Blocks { DRAGGED_IN, BLOWN_OUT, BACK_IN_PLACE }

    /**
     * One run of blocks.
     *
     * @param what what they do
     * @param clock its own seconds
     * @param life how long it lasts
     * @param few how many of them there are, 1 all
     */
    public record Run(Blocks what, double clock, double life, double few) {
    }

    /**
     * @param k seconds from the jump
     * @return the blocks dragged down the way in, or null
     */
    public static Run draggedIn(double k) {
        double q = k + SPIN_UP_SECONDS - 0.3;
        return q > 0 && k - SHUT_AT < 1 ? new Run(Blocks.DRAGGED_IN, q, SHUT_AT + SPIN_UP_SECONDS + 0.5, 0.5) : null;
    }

    /**
     * @param q seconds from the drop-out
     * @return the blocks blown out of the way out, or null
     */
    public static Run blownOut(double q) {
        double b = q - OUT_AT;
        return b > 0 && b < 3.2 ? new Run(Blocks.BLOWN_OUT, b, 3.2, 0.55) : null;
    }

    /**
     * @param clock seconds from the jump or the drop-out
     * @param in whether it is the way in
     * @return the blocks flying back into its place, or null
     */
    public static Run backInPlace(double clock, boolean in) {
        double z = clock - (in ? SHUT_AT : BACK_AT);
        return z > -0.1 && z < 1.6 ? new Run(Blocks.BACK_IN_PLACE, z + 0.1, 3, 1) : null;
    }

    /**
     * The burst of light at a hole as it bursts open, or as it is shut.
     *
     * @param clock seconds from the jump or the drop-out
     * @param in whether it is the way in
     * @return its size in the hole's radii, 0 none
     */
    public static double burst(double clock, boolean in) {
        if (in) {
            double z = clock - SHUT_AT;
            return z > 0.6 ? 2.2 * Math.exp(-(z - 0.6) * 4) : 0;
        }
        double b = clock - OUT_AT;
        return b > 0 && b < 3.2 ? 5 * Math.exp(-b * 3) : 0;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What her crew see and feel

    /**
     * @param left seconds to the drop-out, NaN when unknown
     * @return how bright the light at the end of the tunnel is, 0 to 1
     */
    public static double endLight(double left) {
        return Double.isNaN(left) ? 0 : ease(-3.4, -0.2, -left);
    }

    /**
     * The flash of the jump, and of the way out.
     *
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, NaN when none is near
     * @return 0 to 1
     */
    public static double flash(double k, double q) {
        return Math.max(k > CUT_SECONDS ? 0.8 * Math.exp(-k * 4) : 0, q > 0 ? 0.9 * Math.exp(-q * 4) : 0);
    }

    /**
     * How much of the magenta light falls into the room: the hole's as she nears it, the flash, and the light at the
     * tunnel's end.
     *
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, NaN when none is near
     * @param left seconds to the drop-out in the tunnel, NaN otherwise
     * @param dim reduced flash
     * @return 0 to about 1.2
     */
    public static double room(double k, double q, double left, boolean dim) {
        double hole = k < CUT_SECONDS ? wayIn(k).open() * 0.5 : 0;
        double end = Double.isNaN(left) ? 0 : ease(-2.6, -0.1, -left) * 1.1 + 0.06;
        return Math.max(Math.max(hole, end), flash(k, q) * (dim ? 0.24 : 1.2));
    }

    /**
     * The Movie's shake aboard: it builds as the hole takes her, runs on through the jump, trembles in the tunnel, and
     * builds again to the way out.
     *
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, negative while still in the tunnel, NaN when unknown
     * @param tunnel whether she is in the tunnel
     * @return how hard she shakes
     */
    public static double shake(double k, double q, boolean tunnel) {
        double s = tunnel ? 0.16 : 0;
        if (!Double.isNaN(k)) {
            s += bump(k, -1.2, 0, 0.6, 2) * 1.1 + 1.7 * Math.max(0.6 * knock(k + 2.9), knock(k - 0.1));
        }
        if (!Double.isNaN(q)) {
            s += bump(q, -1.6, -0.1, 0.3, 1.6) + 1.7 * Math.max(knock(q - OUT_AT), 0.5 * knock(q - BACK_AT - 0.85));
        }
        return s;
    }

    private static double knock(double q) {
        return q < 0 || q > 3 ? 0 : WarpMotion.rattle(q, 0, 1);
    }

    /**
     * One blow the picture breaks into tiles at.
     *
     * @param along where, in her lengths from her place, or from her crew's eyes when {@code aboard}
     * @param size how big, in her lengths
     * @param strength how strong, 1 the Movie's
     * @param clock seconds since it
     */
    public record Blow(double along, double size, double strength, double clock) {
        /** @return how far the tiles are thrown now, before distance */
        public double thrown() {
            return clock < 0 ? 0 : 0.42 * Math.exp(-clock * 2.4) * strength;
        }
    }

    /**
     * The strongest blow now.
     *
     * @param k seconds from the jump, NaN when none is near
     * @param q seconds from the drop-out, NaN when none is near
     * @param aboard whether her crew are looking, for whom the way out bursts ahead of them
     * @return the blow, or null
     */
    public static Blow blow(double k, double q, boolean aboard) {
        Blow best = null;
        if (!Double.isNaN(k)) {
            boolean through = aboard && k >= CUT_SECONDS;
            double hole = aboard ? fromBridge(HOLE_AHEAD, departure(k, 0, 0, false)) : HOLE_AHEAD;
            best = through ? new Blow(4 + BRIDGE_BACK, HOLE_RADIUS / 1.05, 1, k - 0.1)
                    : stronger(new Blow(hole, HOLE_RADIUS / 1.05, 0.6, k + SPIN_UP_SECONDS - 0.5),
                            new Blow(hole, HOLE_RADIUS / 1.05, 1, k - SHUT_AT - 0.6));
        }
        if (!Double.isNaN(q)) {
            best = stronger(best,
                    stronger(new Blow(aboard ? 2 + BRIDGE_BACK : HOLE_BEHIND, HOLE_RADIUS / 1.05, 1, q - OUT_AT),
                    new Blow(HOLE_BEHIND, HOLE_RADIUS / 1.05, 0.5, q - BACK_AT - 0.85)));
        }
        return best == null || best.thrown() <= 0.004 ? null : best;
    }

    private static Blow stronger(Blow a, Blow b) {
        return a == null || b.thrown() > a.thrown() ? b : a;
    }
}
