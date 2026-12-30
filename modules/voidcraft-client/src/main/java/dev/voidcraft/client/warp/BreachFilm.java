package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;

/**
 * A ship breaking into another's warp, as the Movie times it ({@code movie.js}, {@code worldInv} and
 * {@code worldJoin}): seconds {@code q} from the tear, so everything before it is negative. Pure numbers for what
 * gives way, the light and the shaking; nothing here draws, and the same {@code q} always gives the same picture.
 *
 * <p>By the ordinary warp she tears a hole in the bubble's wall. By transwarp ({@link Bore}) she bores through the
 * tunnel's. By Riptide ({@link Soak}) nothing breaks: the stream reaches out for her and takes her in.
 */
public final class BreachFilm {

    /** When she is first seen coming. */
    public static final double FIRST = -ChaseRoad.RIP;
    /** When what gave way has healed. */
    public static final double HEALED = 5.2;

    private BreachFilm() {
    }

    /** @return when it is over: she is in her own place and nothing of it is left to see */
    public static double last(Warp.Kind way) {
        return ChaseRoad.END - ChaseRoad.tear(way);
    }

    /**
     * @param later how long after the first of them she comes, seconds ({@link ChaseRoad#delay}): she is at the wall
     *     only half as much later, and leans on it for longer
     * @return how far the wall is dented in by her, 0 to 1
     */
    public static double push(double q, double later) {
        return WarpMotion.bump(q, -4.0 - later / 2, -0.2, -0.1, 0.3);
    }

    /** @return how strongly rings run over the wall from where she leans, 0 to 1 */
    public static double ripple(double q, double later) {
        double meets = -4.0 - later / 2;
        return WarpMotion.bump(q, meets - 0.3, meets + 1.4, 0.8, 3.9) * (0.45 + 0.55 * WarpMotion.ease(meets, 0.0, q));
    }

    /** @return how far the cracks have run; past 1 they fade */
    public static double crack(double q, double later) {
        return q > 0.0 ? 1.0 + q : Math.pow(WarpMotion.ease(-2.7 - later / 2, -0.05, q), 1.4);
    }

    /** @return how open the hole is, 0 to 1: torn in a second, healed shut behind her */
    public static double open(double q) {
        return WarpMotion.ease(-0.12, 0.95, q) * (1.0 - WarpMotion.ease(2.1, 4.4, q));
    }

    /** @return the light of the tear, 1 at the tear and gone in about two seconds; 0 before it */
    public static double flash(double q) {
        return q < 0.0 ? 0.0 : Math.exp(-2.1 * q);
    }

    /** @return how hard both hulls strain, 0 to 1: what the shaking follows */
    public static double strain(double q) {
        return WarpMotion.bump(q, -4.0, -3.0, -0.2, 0.3);
    }

    /** @return how much of her own bubble is there, 0 to 1: it comes with her, and bursts as she breaks in */
    public static double ownLeft(double q) {
        return 1.0 - WarpMotion.ease(0.1, 1.0, q);
    }

    /**
     * @param much how much is left of a break-in that came to nothing, 1 to 0
     * @return how far whoever tried has dropped back, or the one she was after has drawn off, her lengths
     */
    public static double dropped(double much) {
        double gone = 1.0 - much;
        return 7.0 * gone * gone;
    }

    /**
     * How the picture itself is thrown over as the wall gives way ({@code movie.js}: {@code br}).
     *
     * @param first seconds from the first one's tear
     * @param t a running clock, seconds
     * @return the roll, radians
     */
    public static double lurch(Warp.Kind way, double first, double t) {
        double after = Math.max(0.0, first);
        return switch (way) {
            case NORMAL -> WarpMotion.jolt(t, 3) * (0.35 * strain(first) + 2.2 * after * Math.exp(-1.5 * after))
                    * 0.008;
            case TRANSWARP -> WarpMotion.jolt(t, 3) * (0.45 * Bore.push(first)
                    + (first > 0.0 ? 1.6 * Math.exp(-1.6 * after) : 0.0)) * 0.007;
            case RIPTIDE -> WarpMotion.wob(t * 1.6, 3) * Soak.reach(first) * 1.2 * 0.007;
        };
    }

    /** @return her own bubble's size: flung wide as it bursts */
    public static double ownSize(double q) {
        return 1.0 + 0.35 * WarpMotion.ease(0.0, 1.0, q);
    }

    /** @return how much shorter her own bubble is as she leans on the wall: 1 at rest */
    public static double ownSqueeze(double q, double later) {
        double meets = -4.0 - later / 2;
        return 1.0 - 0.16 * WarpMotion.bump(q, meets, meets + 1.4, -0.1, 0.2);
    }

    /** @return how much of the other bubble is stretched to hold her too, 0 to 1 */
    public static double shared(double q) {
        return WarpMotion.ease(-0.1, 2.4, q);
    }

    /**
     * The shaking felt aboard either ship. The strain builds it, the tear is one hard knock.
     *
     * @param motionReduced whether the player asked for less motion, which stills it
     * @return 0 to 1
     */
    public static double shake(double q, boolean motionReduced) {
        double strain = strain(q);
        return motionReduced ? 0.0 : Math.min(1.0, 0.45 * strain * strain + flash(q));
    }

    /** Boring through a transwarp tunnel's wall: seconds from the first one's tear, for they all come by one hole. */
    public static final class Bore {

        private static final double SHUT = 3.1;

        private Bore() {
        }

        /** @return how hard she drives at the wall, 0 to 1 */
        public static double push(double q) {
            return WarpMotion.bump(q, -4.0, -0.7, -0.1, 0.4);
        }

        /**
         * @param together how many come through it
         * @return when the gap begins to close behind the last of them, seconds from the first one's tear
         */
        public static double shut(int together) {
            int last = Math.max(0, together - 1);
            return SHUT + ChaseBerths.delay(Warp.Kind.TRANSWARP, last) + last * 0.12;
        }

        /** @return how lit the seams of the wall's blocks are, 0 to 1 */
        public static double seams(double q, double shut) {
            return WarpMotion.ease(-4.2, -1.6, q) * (1.0 - WarpMotion.ease(shut + 0.4, shut + 1.6, q));
        }

        /** @return how open the gap is, 0 to 1 */
        public static double open(double q, double shut) {
            return WarpMotion.ease(-0.12, 0.8, q) * (1.0 - WarpMotion.ease(shut, shut + 1.2, q));
        }

        /** @return how far the square of light has run as the last block falls back in, 0 while there is none */
        public static double square(double q, double shut) {
            return q > shut + 1.0 && q < shut + 4.0 ? (q - shut - 1.0) * 3.2 : 0.0;
        }

        /** @return the light of the break */
        public static double flash(double q) {
            return q < 0.0 ? 0.0 : Math.exp(-3.0 * q);
        }
    }

    /** Soaking into a Riptide's stream. */
    public static final class Soak {

        private Soak() {
        }

        /** @return how far the stream bulges out to meet her, 0 to 1 */
        public static double reach(double q) {
            return WarpMotion.bump(q, -1.7, 0.4, 1.8, 4.6);
        }

        /** @return how far she has melted in, 0 to 1 */
        public static double melt(double q) {
            return WarpMotion.ease(0.3, 3.7, q);
        }

        /** @return how far her colour has soaked back along the stream, 0 to 1 */
        public static double colour(double q) {
            return 0.95 * WarpMotion.ease(0.0, 0.5, melt(q));
        }

        /** @return how bright the light round her is: a comet's, dimmer once it has run into the stream */
        public static double comet(double q) {
            return 1.2 - 0.58 * melt(q) + 0.5 * reach(q);
        }

        /** @return how long her tail is, her lengths */
        public static double tail(double q) {
            return 1.6 + 1.1 * WarpMotion.bump(melt(q), 0.1, 0.5, 0.6, 1.0);
        }

        /** @return seconds since the water was thrown up where she went through; negative before */
        public static double wash(double q) {
            return q - 2.0;
        }
    }
}
