package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;

/**
 * What one tractor beam looks like at one moment, from how long it has been there and how it ended: the approved film's
 * numbers (tractor handoff, tb-film.js {@code mk} and tb-modes.js {@code beam}). Pure.
 *
 * <p>It reaches out in 0.42 s and flares as it lands. Let go, it draws back to the emitter in 0.72 s, except a push,
 * whose rest runs on after the hull. Torn, it breaks in the middle and each half whips back to its own end in 0.55 s.
 */
final class BeamFilm {

    /** How long it takes to cross, seconds. */
    static final double REACH = 0.42;
    static final double RELEASE = 0.72;
    static final double RELEASE_PUSH = 0.70;
    static final double SNAP = 0.55;

    private static final int MOST_LOOKS = 26;
    private static final int LEAST_LOOKS = 6;

    private BeamFilm() {
    }

    /**
     * One drawn length of a beam.
     *
     * @param power how bright, 1 for a beam that holds
     * @param strain 0 blue to 1 amber and shaking
     * @param way which way it runs and how fast, over 0 toward the grip
     * @param from where it begins, as a share of the beam
     * @param to how far it has come, as a share of the beam
     * @param front how bright its front is
     * @param bow how far its middle is bowed aside, as a share of its length
     * @param motes how many of its motes show, 0 to 1
     */
    record Piece(double power, double strain, double way, double from, double to, double front, double bow,
            double motes) {
    }

    /**
     * How wide it is, metres.
     *
     * @param emitter its radius where it leaves
     * @param grip its radius where it holds
     */
    record Width(double emitter, double grip) {

        /**
         * @param size the emitter's size against a standard one
         * @param length the beam's length
         * @param held how wide the held hull is; 0 when not known
         */
        static Width of(double size, double length, double held) {
            double grip = Math.min(7.6 * size, Math.min(length * 0.2, held * 0.5));
            return new Width(Math.max(0.2, Math.min(1.9 * size, length * 0.3)), Math.max(0.6, grip));
        }

        /**
         * How far from its straight axis any of it can be, not counting how far it is bowed.
         *
         * @param length the beam's length
         * @param strain 0 to 1
         */
        double reach(double length, double strain) {
            double most = 0.0;
            for (int i = 0; i <= 16; i++) {
                double u = i / 16.0;
                most = Math.max(most, (emitter + (grip - emitter) * Math.pow(u, 1.4))
                        * (1.0 + 0.7 * Math.exp(-u * length / emitter * 0.35)));
            }
            return most * 1.04 * 1.5 * (1.0 + 0.12 * strain) + strain * strain * grip * 0.4;
        }
    }

    /**
     * @param mode what the beam does
     * @param age seconds since it began to reach out
     * @param ended seconds since it ended, under 0 while it holds
     * @param snapped whether it was torn
     * @param strain 0 to 1
     * @return what to draw: one piece, two for a torn beam, none once it is gone
     */
    static List<Piece> pieces(TractorMode mode, double age, double ended, boolean snapped, double strain) {
        if (ended >= 0.0 && snapped) {
            double q = ease(0.0, SNAP, ended);
            if (q >= 1.0) {
                return List.of();
            }
            double power = 1.6 * (1.0 - q * 0.6);
            double bow = 0.12 * (1.0 - q);
            double motes = 0.6 * (1.0 - q);
            return List.of(new Piece(power, 1.0, 2.0, 0.0, 0.5 * (1.0 - q), 3.0, bow, motes),
                    new Piece(power, 1.0, 2.0, 0.5 + 0.5 * q, 1.0, 3.0, bow, motes));
        }
        double reach = Math.pow(ease(0.0, REACH, age), 1.3);
        double power = ease(0.0, 0.25, age) * (1.0 + 1.6 * Math.exp(-3.2 * Math.max(0.0, age - REACH)));
        double bow = strain * strain * 0.05;
        double motes = ease(0.3, 1.2, age);
        if (ended < 0.0) {
            return List.of(new Piece(power, strain, way(mode), 0.0, reach, age < 0.5 ? 1.0 : 0.04, bow, motes));
        }
        if (mode == TractorMode.PUSH) {
            double q = ease(0.0, RELEASE_PUSH, ended);
            return q >= 1.0 ? List.of()
                    : List.of(new Piece(1.0 - q * 0.6, strain, 0.6, q, reach, 0.04, bow, motes * (1.0 - q)));
        }
        double left = (1.0 - ease(0.0, RELEASE, ended)) * reach;
        return left <= 0.0 ? List.of()
                : List.of(new Piece(power * (0.7 + left * 0.6), strain, way(mode), 0.0, left, 1.2, bow, motes * left));
    }

    private static double way(TractorMode mode) {
        return switch (mode) {
            case PULL -> -1.3;
            case PUSH -> 1.8;
            case TOW -> 0.2;
            case DOCK -> -1.1;
            default -> 0.35;
        };
    }

    /**
     * How many looks the shader takes along one ray, so that many beams together stay within what a frame can spare.
     *
     * @param beams how many are drawn in this view
     * @param metres how far off the nearest part of this one is
     */
    static int looks(int beams, double metres) {
        double share = 1.0 / (1.0 + 0.2 * (Math.max(1, beams) - 1));
        double near = Math.max(0.45, Math.min(1.0, 60.0 / Math.max(1.0, metres)));
        return Math.max(LEAST_LOOKS, (int) (MOST_LOOKS * share * near));
    }

    /** The film's own easing. */
    static double ease(double from, double to, double at) {
        double t = Math.max(0.0, Math.min(1.0, (at - from) / (to - from)));
        return t * t * (3.0 - 2.0 * t);
    }
}
