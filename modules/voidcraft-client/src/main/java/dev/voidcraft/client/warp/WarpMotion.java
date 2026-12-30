package dev.voidcraft.client.warp;

/**
 * How the bridge demo Movie moves a ship in and out of her normal warp, and the size of the bubble round her: the
 * Movie's {@code tripShip} ({@code movie.js}, kind {@code 'n'}), its {@code own} and {@code big1}, its {@code netZ},
 * {@code wob} and {@code jolt}, as pure functions of a clock. A client draws a ship it watches from outside with this
 * pose as a render-only offset of her hull, never touching her physics; her own crew never see their ship move, they
 * feel it in the sky and the shake ({@link WarpVisuals#shake}).
 *
 * <p>Distances are in her own lengths ({@link #shipLength}, the Movie's {@code La}), along her own axes: {@code along}
 * toward her bow, {@code right} and {@code up} across her. Clocks are seconds: the departure's from the snap (negative
 * through the 3 s spin-up), the arrival's from the moment she drops out (negative while she is still coming in).
 */
public final class WarpMotion {

    /** How far back she crouches before the snap, in her lengths. */
    public static final double CROUCH = 0.62;
    /** How long before the snap the crouch begins. */
    public static final double CROUCH_SECONDS = 1.3;
    /** How long after the snap she is still seen, stretched and shooting away. */
    public static final double GONE_AFTER = 0.3;
    /** How long before she comes to rest she is first seen, stretched and coming in. */
    public static final double ARRIVAL_LEAD = 0.3;
    /** How long the arrival goes on: the net's catch, the bounce, the bubble fading. */
    public static final double ARRIVAL_SECONDS = 3.4;

    private WarpMotion() {
    }

    /**
     * Her pose relative to where she really is, and her bubble.
     *
     * @param along toward her bow, her lengths
     * @param right to her right, her lengths
     * @param up up her own up, her lengths
     * @param stretch how long she is drawn along her bow, 1 her own length (the Movie's {@code st})
     * @param visible whether she is drawn at all
     * @param bubble how much of her bubble there is, 0 to 1 (the Movie's {@code al})
     * @param reveal how far the bubble has swept over her from the bow to the stern, 0 to 1 (the Movie's {@code rv})
     * @param swell how much bigger than its own size the bubble is (the Movie's {@code gr})
     * @param engines how bright her engines are, 1 at rest (the Movie's {@code glow})
     */
    public record Pose(double along, double right, double up, double stretch, boolean visible, double bubble,
            double reveal, double swell, double engines) {

        /** At rest, no bubble. */
        public static final Pose REST = new Pose(0, 0, 0, 1, true, 0, 1, 1, 1);

        /** @return whether this pose moves or stretches her at all */
        public boolean moved() {
            return along != 0 || right != 0 || up != 0 || stretch != 1 || !visible;
        }
    }

    /**
     * Her departure, as the Movie's normal warp draws it from outside: the bubble sweeps over her from 3.1 s before
     * the snap; from 1.3 s before it she crouches back, shaking, and squeezes a tenth shorter; at the snap she
     * stretches fifty-fold and shoots off bow first, gone in 0.3 s.
     *
     * @param k seconds from the snap
     * @param t the clock, for the shake
     * @param calm reduced motion: no shake, a quarter of the crouch, no stretch or shot (she fades with her bubble)
     * @return her pose
     */
    public static Pose departure(double k, double t, boolean calm) {
        double bubble = ease(-3, -1.3, k);
        double reveal = ease(-3.1, -1.2, k);
        double engines = 1 + 0.9 * ease(-3, 0, k);
        if (k < -CROUCH_SECONDS) {
            return new Pose(0, 0, 0, 1, true, bubble, reveal, 1, engines);
        }
        if (k < 0) {
            double c = ease(-CROUCH_SECONDS, -0.05, k);
            if (calm) {
                return new Pose(-CROUCH * c * 0.25, 0, 0, 1, true, bubble, reveal, 1, engines);
            }
            // Still by the instant she is held on while the server has yet to say she has gone: at 0.008 of her length a
            // 300 m ship would be thrown metres from side to side, five times a second, for as long as that takes.
            double s = 0.008 * c * (1 - ease(-0.05, -WarpVisuals.HELD_SECONDS, k));
            return new Pose(-CROUCH * c, jolt(t, 3) * s, jolt(t, 6) * s, 1 - 0.10 * c, true, bubble,
                    reveal, 1, engines);
        }
        boolean visible = k < GONE_AFTER;
        if (calm) {
            return new Pose(-CROUCH * 0.25, 0, 0, 1, false, 1 - ease(0, GONE_AFTER, k), 1, 1, engines);
        }
        return new Pose(-CROUCH + 7 * k + 820 * k * k, 0, 0, 0.9 + k * 52, visible, visible ? 1 : 0, 1, 1, engines);
    }

    /**
     * Her arrival, as the Movie's normal warp draws it from outside: for 0.3 s she comes in down her lane stretched
     * and fast; at the drop-out the net ahead of her bow catches her, throws her on and back ({@link #netZ}) while she
     * springs in length, and her bubble fades as it swells by two-fifths.
     *
     * @param q seconds from the drop-out
     * @param calm reduced motion: she is simply there, her bubble fading
     * @return her pose
     */
    public static Pose arrival(double q, boolean calm) {
        if (q < 0) {
            if (calm) {
                return new Pose(0, 0, 0, 1, q > -ARRIVAL_LEAD, 1, 1, 1, 2);
            }
            double a = -q;
            return new Pose(-(7 * a + 820 * q * q), 0, 0, 1 + a * 52, q > -ARRIVAL_LEAD, 1, 1, 1, 2);
        }
        double bubble = Math.exp(-q * 1.9);
        double swell = 1 + 0.4 * (1 - Math.exp(-q * 3));
        double engines = 1 + Math.exp(-q);
        if (calm) {
            return new Pose(0, 0, 0, 1, true, bubble, 1, swell, engines);
        }
        return new Pose(netZ(q) * 0.95, 0, 0, 1 - 0.2 * Math.exp(-q * 4) * Math.cos(q * 9), true, bubble, 1, swell,
                engines);
    }

    /**
     * Her place in her bubble once she is in warp space: she comes up into the picture from behind, stretched, and
     * settles.
     *
     * @param q seconds since warp space opened round her
     * @param calm reduced motion: she is simply there
     * @return her pose
     */
    public static Pose underWay(double q, boolean calm) {
        double e = calm ? 0 : Math.exp(-Math.max(0, q) * 2.6);
        double s = calm ? 0 : Math.exp(-Math.max(0, q) * 4);
        return new Pose(-7 * e, 0, 0, 1 + 2.5 * s, true, 1, 1, 1, 1.9);
    }

    /** How long one of a group is seen going on ahead before she drops out of the lane, seconds. */
    public static final double LEAVING_SECONDS = 0.8;

    /**
     * One of her group who drops out before her, seen from the lane: she draws away ahead, longer and longer, and is
     * gone; what {@link #underWay} does as she comes in, the other way round.
     *
     * @param left seconds to her drop-out, NaN when it is not known
     * @param calm reduced motion: she is there until she is gone
     * @return {how far ahead she is, her lengths; how much longer; 1 while she is there}
     */
    public static double[] outOfLane(double left, boolean calm) {
        if (!(left < LEAVING_SECONDS)) {
            return new double[] {0, 1, 1};
        }
        double k = calm ? 0 : 1 - Math.max(0, left) / LEAVING_SECONDS;
        return new double[] {9 * k * k * k, 1 + 2.5 * k * k, left > 0 ? 1 : 0};
    }

    /** How far behind her middle the Movie's bridge looks out from, in her lengths. */
    public static final double BRIDGE_BACK = 0.45;
    /** How long after the snap the Movie's bridge is still in ordinary space, being thrown through the strings. */
    public static final double THROWN_SECONDS = 0.05;

    /**
     * Where the bow's middle is from her crew's eyes, as the Movie's bridge sees it: ahead of them, drawing away as she
     * crouches, rushing at them and past as she is thrown through it at the snap, and round her again in warp space.
     *
     * @param k seconds from the snap
     * @param t the clock
     * @param calm reduced motion: it stays where it is
     * @return {right, up, ahead}, in her lengths
     */
    public static double[] bowFromBridge(double k, double t, boolean calm) {
        if (calm || k >= THROWN_SECONDS) {
            return new double[] {0, 0, BRIDGE_BACK};
        }
        Pose p = departure(k, t, false);
        return new double[] {-p.right(), -p.up(), BRIDGE_BACK - p.along()};
    }

    /**
     * How far ahead of her crew's eyes the net that catches her is: she runs into it, is thrown on and back with it,
     * and drifts on through it as it fades.
     *
     * @param q seconds from the drop-out
     * @param calm reduced motion
     * @return how far ahead, in her lengths, from half her own length
     */
    public static double netFromBridge(double q, boolean calm) {
        return calm ? 0.5 + BRIDGE_BACK : 0.5 + BRIDGE_BACK - arrival(Math.max(0, q), false)
                .along() - 0.3 * Math.max(0, q);
    }

    /**
     * How far the net is pushed out after it catches her, in her lengths: on, back and settling.
     *
     * @param q seconds from the drop-out
     * @return the push, 0 before the drop-out
     */
    public static double netZ(double q) {
        return q <= 0 ? 0 : 2.5 * Math.exp(-q * 1.9) * Math.sin(q * 6.4);
    }

    /**
     * The Movie's {@code big1}: her biggest measure, her length or her breadth and height made a little bigger.
     *
     * @param sx her breadth, metres
     * @param sy her height, metres
     * @param sz her length, metres
     * @return one of her lengths, metres
     */
    public static double shipLength(double sx, double sy, double sz) {
        return Math.max(sz, Math.max(sx * 1.3, sy * 1.7));
    }

    /**
     * The Movie's {@code own}: the bubble round one hull, half her size on each axis plus a margin a fifth of her
     * length.
     *
     * @param sx her breadth, metres
     * @param sy her height, metres
     * @param sz her length, metres
     * @return the bubble's radii across, up and along her
     */
    public static double[] bubbleRadii(double sx, double sy, double sz) {
        double big = shipLength(sx, sy, sz);
        return new double[] {sx * 0.5 + big * 0.2, sy * 0.5 + big * 0.22, sz * 0.5 + big * 0.24};
    }

    /**
     * The bubble's radius along her bow for a stretch: it lengthens with her only once she is stretched past 1.25.
     *
     * @param radius its radius at rest
     * @param stretch her stretch
     * @return its radius along her
     */
    public static double bubbleLength(double radius, double stretch) {
        return radius * Math.max(1, stretch * 0.8);
    }

    /**
     * The Movie's bow net: how wide it is round her, in metres for one of its units.
     *
     * @param sx her breadth, metres
     * @param sy her height, metres
     * @param sz her length, metres
     * @return the bow net's scale
     */
    public static double bowScale(double sx, double sy, double sz) {
        double la = shipLength(sx, sy, sz);
        return la * Math.max(0.62, bubbleRadii(sx, sy, sz)[0] / la * 1.55);
    }

    /**
     * The bow's tension: rising over the last 1.7 s of the spin-up, then ringing down after the snap.
     *
     * @param k seconds from the snap
     * @return the tension, 0 to 1 (negative while it rings)
     */
    public static double tension(double k) {
        return k < 0 ? Math.pow(ease(-1.7, -0.05, k), 1.3) : Math.exp(-k * 2.4) * Math.cos(k * 9) * 0.55;
    }

    /**
     * The Movie's sway: how a ship drifts about her place in the bubble, on every axis and in roll.
     *
     * @param t the clock
     * @param transit whether she is under way, where she sways a third more and rolls slowly from side to side
     * @return {right, up, along} in her lengths, then her roll in radians
     */
    public static double[] sway(double t, boolean transit) {
        double k = transit ? 1.3 : 1;
        return new double[] {wob(t * 0.7, 1) * 0.03 * k, wob(t * 0.6, 2) * 0.04 * k, wob(t * 0.45, 3) * 0.05 * k,
            0.05 * wob(t, 5) + (transit ? 0.12 * Math.sin(t * 0.4) : 0)};
    }

    /**
     * What of her sway her crew feel in the room about them. The rest shows in the sky, which turns the other way: she
     * rolls, and they lean less than she does.
     *
     * @param t the clock
     * @return the room's drift to her right and up, metres, and its roll about her bow, radians
     */
    public static double[] deck(double t) {
        return new double[] {wob(t * 0.7, 1) * 0.06, wob(t * 0.6, 2) * 0.05, sway(t, true)[3] * 0.3};
    }

    /**
     * How much of the sway a ship seen leaving has: none before her spin-up is seen, so she never jumps into it.
     *
     * @param k seconds from the snap
     * @return 0 to 1
     */
    public static double departureSway(double k) {
        return ease(-3, -1.6, k);
    }

    /**
     * How much of the sway a ship seen arriving has: it settles as her bubble goes, and is gone when she is let go.
     *
     * @param q seconds from the drop-out
     * @return 1 to 0
     */
    public static double arrivalSway(double q) {
        return 1 - ease(0.8, ARRIVAL_SECONDS - 0.1, q);
    }

    /**
     * The Movie's {@code rattle}: how hard the snap or the net's catch shakes whoever is near.
     *
     * @param q seconds from the snap or the catch
     * @param distance how far off it is, metres
     * @param size its size, metres
     * @return 0 to 1.6
     */
    public static double rattle(double q, double distance, double size) {
        double near = 1 / (1 + Math.max(0, distance / (size * 7) - 1));
        double e = ease(-1.4, 0, q);
        return Math.min(1.6, near * (q < 0 ? 0.22 * e * e : 1.5 * Math.exp(-q * 4.5) + 0.3 * Math.exp(-q * 1.6)));
    }

    /** The Movie's slow sway: three sines. */
    public static double wob(double t, double s) {
        return Math.sin(t * 1.3 + s) * 0.6 + Math.sin(t * 2.9 + s * 2.3) * 0.3 + Math.sin(t * 5.3 + s * 4.1) * 0.12;
    }

    /** The Movie's jolt: two fast sines. */
    public static double jolt(double t, double s) {
        return Math.sin(t * 31 + s) * 0.55 + Math.sin(t * 43.7 + s * 2) * 0.45;
    }

    /** The Movie's {@code ez}: a smooth step from a to b (either way round). */
    public static double ease(double a, double b, double v) {
        double x = Math.max(0, Math.min(1, (v - a) / (b - a)));
        return x * x * (3 - 2 * x);
    }

    /** Up from a to b, held, down from c to d: the Movie's {@code bump}. */
    public static double bump(double t, double a, double b, double c, double d) {
        return ease(a, b, t) * (1 - ease(c, d, t));
    }
}
