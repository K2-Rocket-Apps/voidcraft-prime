package dev.voidcraft.client.warp;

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
    public static final double FIRST = -5.0;
    /** When what gave way has healed. */
    public static final double HEALED = 5.2;
    /** When she has reached her own place and nothing of it is left to see. */
    public static final double LAST = 9.5;

    private BreachFilm() {
    }

    /** @return how far the wall is dented in by her, 0 to 1 */
    public static double push(double q) {
        return WarpMotion.bump(q, -4.0, -0.2, -0.1, 0.3);
    }

    /** @return how strongly rings run over the wall from where she leans, 0 to 1 */
    public static double ripple(double q) {
        return WarpMotion.bump(q, -4.3, -2.6, 0.8, 3.9) * (0.45 + 0.55 * WarpMotion.ease(-4.0, 0.0, q));
    }

    /** @return how far the cracks have run; past 1 they fade */
    public static double crack(double q) {
        return q > 0.0 ? 1.0 + q : Math.pow(WarpMotion.ease(-2.7, -0.05, q), 1.4);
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
        return WarpMotion.ease(FIRST, FIRST + 0.5, q) * (1.0 - WarpMotion.ease(0.1, 1.0, q));
    }

    /** @return her own bubble's size: flung wide as it bursts */
    public static double ownSize(double q) {
        return 1.0 + 0.35 * WarpMotion.ease(0.0, 1.0, q);
    }

    /** @return how much shorter her own bubble is as she leans on the wall: 1 at rest */
    public static double ownSqueeze(double q) {
        return 1.0 - 0.16 * WarpMotion.bump(q, -4.0, -2.6, -0.1, 0.2);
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

    /** Boring through a transwarp tunnel's wall. */
    public static final class Bore {

        private static final double SHUT = 3.1;

        private Bore() {
        }

        /** @return how hard she drives at the wall, 0 to 1 */
        public static double push(double q) {
            return WarpMotion.bump(q, -3.0, -0.7, -0.1, 0.4);
        }

        /** @return how lit the seams of the wall's blocks are, 0 to 1 */
        public static double seams(double q) {
            return WarpMotion.ease(-3.2, -0.6, q) * (1.0 - WarpMotion.ease(SHUT + 0.4, SHUT + 1.6, q));
        }

        /** @return how open the gap is, 0 to 1 */
        public static double open(double q) {
            return WarpMotion.ease(-0.12, 0.8, q) * (1.0 - WarpMotion.ease(SHUT, SHUT + 1.2, q));
        }

        /** @return how far the square of light has run as the last block falls back in, 0 while there is none */
        public static double square(double q) {
            return q > SHUT + 1.0 && q < LAST ? (q - SHUT - 1.0) * 2.6 : 0.0;
        }

        /** @return the light of the break */
        public static double flash(double q) {
            return q < 0.0 ? 0.0 : Math.exp(-3.0 * q);
        }

        /** @return how far she is still rolled as she comes through, radians */
        public static double roll(double q, boolean calm) {
            return calm || q < 0.35 ? 0.0 : 2.3 * Math.exp(-(q - 0.35) * 1.15) * (1.0 - WarpMotion.ease(4.0, 6.0, q));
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

        /** @return how much of her own bubble is there, 0 to 1 */
        public static double ownLeft(double q) {
            return WarpMotion.ease(FIRST, FIRST + 0.5, q) * (1.0 - WarpMotion.ease(0.25, 0.95, melt(q)));
        }

        /** @return how far her own bubble is drawn out, 1 at rest */
        public static double ownLength(double q) {
            return 1.0 + 0.5 * WarpMotion.bump(melt(q), 0.1, 0.5, 0.6, 1.0);
        }

        /** @return seconds since the water was thrown up where she went through; negative before */
        public static double wash(double q) {
            return q - 2.0;
        }

        /** @return how far she leans into it, radians */
        public static double roll(double q, boolean calm) {
            return calm ? 0.0 : -0.45 * WarpMotion.bump(q, 1.4, 2.6, 3.4, 5.4);
        }
    }
}
