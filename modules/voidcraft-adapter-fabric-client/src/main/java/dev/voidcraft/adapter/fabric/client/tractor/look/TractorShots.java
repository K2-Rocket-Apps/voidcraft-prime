package dev.voidcraft.adapter.fabric.client.tractor.look;

import java.util.List;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * Where the tractor movie's camera stands: the three approved films' own shots (tractor handoff, tb-film.js and
 * tb-modes.js), as pure functions of the ships that are there. The films' numbers are metres beside a ship 100 m long
 * that one 523 m long holds from 52 m; other ships are watched from as much nearer or farther as they are smaller or
 * larger. What is ahead is along the beam, so a beam that goes down or aside is filmed as the films' is.
 */
final class TractorShots {

    /** The films' held ship, its beam and its holder, metres. */
    private static final double HELD = 100.0;
    private static final double BEAM = 52.0;
    private static final double HOLDER = 523.0;
    /** How much of both ships the films' wide shots have in them, metres. */
    private static final double WIDE = 300.0;
    /** The ship that is brought in, in the third film. */
    private static final double BROUGHT = 23.0;

    private TractorShots() {
    }

    /** The films' shots, and how long each moves for before it stands still, seconds. */
    enum Shot {
        ADRIFT(6.6), ARRIVE(5.8), BRIDGE(5.1), CHARGE(2.62), FIRE(4.48), HOLD(6.4), SURGE(2.5), SNAP(2.0), ALARM(1.5),
        SECOND(1.7), BRAID(6.1), DIES(4.8), REEL(7.0), TOW(7.0), RELEASE(4.0), END(4.6), TRIP(2.0),
        PUSH_ORDER(4.0), PUSHING(6.0), PUSH_FAR(5.0), LET_GO(4.9), DRIFTING(4.5),
        HOME(5.6), NEARING(5.7), DOCKING(5.0), DOCKED(4.0), HOME_END(4.5);

        private final double seconds;

        Shot(double seconds) {
            this.seconds = seconds;
        }

        double seconds() {
            return seconds;
        }
    }

    /** What a viewer may hold in place of the films' cutting: the films' own view buttons. */
    enum Angle {
        FILM, SIDE, FRONT, ABOVE, BEHIND, EMITTER, SECOND_EMITTER, BOTH;

        Angle next(int step) {
            return values()[Math.floorMod(ordinal() + step, values().length)];
        }
    }

    /**
     * The ships, in the world.
     *
     * @param lead the first emitter
     * @param second the second one, nothing when one holds her
     * @param grip where she is held
     * @param held her middle
     * @param heldLength how long she is
     * @param heldBow which way her bow is, unit
     * @param holder the middle of the ship that holds her
     * @param holderLength how long that is
     * @param side the films' x, unit
     * @param up the films' y, unit
     * @param ahead the films' z, unit
     * @param width how wide an emitter is
     * @param dock the port she is brought to
     * @param bridge the eyes on the holder's bridge
     */
    record Scene(Vector3d lead, @Nullable Vector3d second, Vector3d grip, Vector3d held, double heldLength,
            Vector3d heldBow, Vector3d holder, double holderLength, Vector3d side, Vector3d up, Vector3d ahead,
            double width, @Nullable Vector3d dock, @Nullable Vector3d bridge) {

        /** Laid along the beam, with the holder's own up as near as it goes, or her bow when the beam runs up it. */
        static Scene of(Vector3d lead, @Nullable Vector3d second, Vector3d grip, Vector3d held, double heldLength,
                Vector3d heldBow, Vector3d holder, double holderLength, Vector3d holderUp, Vector3d holderBow,
                double width) {
            Vector3d ahead = new Vector3d(held).sub(lead);
            ahead = ahead.lengthSquared() < 1e-6 ? new Vector3d(holderBow) : ahead.normalize();
            Vector3d high = Math.abs(ahead.dot(holderUp)) < 0.9 ? holderUp : new Vector3d(holderBow).negate();
            Vector3d side = new Vector3d(high).cross(ahead).normalize();
            Vector3d up = new Vector3d(ahead).cross(side).normalize();
            return new Scene(lead, second, grip, held, heldLength, heldBow, holder, holderLength, side, up, ahead,
                    width, null, null);
        }

        /** @return the same ships filmed from their other side, for when a hull is in the way */
        Scene mirrored() {
            return new Scene(lead, second, grip, held, heldLength, heldBow, holder, holderLength,
                    new Vector3d(side).negate(), up, ahead, width, dock, bridge);
        }

        private double hand() {
            return Math.signum(side.dot(new Vector3d(up).cross(ahead)));
        }

        private Vector3d middle() {
            return second == null ? new Vector3d(lead) : new Vector3d(lead).lerp(second, 0.5);
        }

        private Vector3d off(Vector3d at, double x, double y, double z, double size) {
            return new Vector3d(at).fma(x * size, side).fma(y * size, up).fma(z * size, ahead);
        }
    }

    /**
     * One frame's camera.
     *
     * @param eye where it is
     * @param at what it looks at
     * @param roll how far it leans, radians
     * @param fov how much it takes in from top to bottom, degrees
     */
    record View(Vector3d eye, Vector3d at, double roll, double fov) {
    }

    private static double lerp(double a, double b, double k) {
        return a + (b - a) * k;
    }

    /**
     * @param shot which one
     * @param s the ships
     * @param age seconds since its cut
     * @return the camera
     */
    static View view(Shot shot, Scene s, double age) {
        double k = BeamFilm.ease(0.0, shot.seconds(), age);
        // Beside an emitter, beside her, beside both ends of the beam, beside both ships, and beside one brought in.
        double e = Math.max(0.5, s.width() / 4.0);
        double h = Math.max(0.2, s.heldLength() / HELD);
        double p = Math.max(0.2, (s.lead().distance(s.grip()) + s.heldLength()) / (BEAM + HELD));
        // Of a holder as large as the films' only the bow is seen; a smaller one is all in the picture.
        double all = s.heldLength() + s.holderLength() + s.lead().distance(s.grip());
        double b = Math.max(Math.max(h, s.holderLength() / HOLDER), Math.min(all, WIDE) / WIDE);
        Vector3d middle = s.middle();
        Vector3d dock = s.dock() == null ? s.lead() : s.dock();
        double hand = s.hand();
        double in = Math.max(0.5, s.heldLength() / BROUGHT);
        return switch (shot) {
            case ADRIFT -> view(s.off(s.held(), lerp(-70, -48, k), lerp(12, 6, k), lerp(150, 108, k), h),
                    s.off(s.held(), lerp(6, 0, k), -6, 0, h), -0.04 * hand, 38);
            case ARRIVE -> {
                double a = lerp(0.62, 2.5, k);
                double r = 0.85 * lerp(2.7, 2.3, k) + 0.8;
                yield view(s.off(s.holder(), Math.sin(a) * r, 0.85 * lerp(0.4, 0.55, k), Math.cos(a) * r,
                        s.holderLength()), new Vector3d(s.holder()), lerp(0.06, -0.04, k) * hand, 40);
            }
            case BRIDGE, ALARM -> s.bridge() == null ? view(Shot.SURGE, s, age)
                    : view(new Vector3d(s.bridge()), new Vector3d(s.bridge()).lerp(s.held(), 0.2), 0, 50);
            case CHARGE -> {
                double a = lerp(-0.85, -0.55, k);
                double r = lerp(30, 20, k);
                yield view(s.off(s.lead(), Math.sin(a) * r, lerp(8, 5, k), Math.cos(a) * r, e),
                        s.off(s.lead(), lerp(5, 3, k), lerp(-0.5, 0, k), lerp(7, 5, k), e), 0.04 * hand,
                        lerp(40, 34, k));
            }
            case FIRE -> {
                Vector3d axis = new Vector3d(s.grip()).sub(s.lead());
                axis = axis.lengthSquared() < 1e-6 ? new Vector3d(s.ahead()) : axis.normalize();
                Vector3d aside = new Vector3d(axis).cross(s.up());
                aside = aside.lengthSquared() < 0.01 ? new Vector3d(s.side()).negate() : aside.normalize().mul(hand);
                Vector3d m = new Vector3d(s.lead()).lerp(s.grip(), 0.48);
                yield view(new Vector3d(m).fma(lerp(96, 84, k) * p, aside).fma(lerp(9, 7, k) * p, s.up()),
                        new Vector3d(m).fma(lerp(-2, 6, k) * p, axis), 0, 38);
            }
            case HOLD -> {
                double a = lerp(-1.25, -0.55, k);
                yield view(s.off(s.held(), Math.sin(a) * 110, lerp(30, 16, k), -Math.cos(a) * 60.5 - 18, p),
                        s.off(s.held(), 0, -3, -30, p), 0, 40);
            }
            case SURGE -> {
                Vector3d m = new Vector3d(s.lead()).lerp(s.held(), 0.55);
                yield view(s.off(m, lerp(126, 116, k), lerp(16, 22, k), lerp(-8, 4, k), p),
                        s.off(m, 0, 0, lerp(4, 10, k), p), 0, 42);
            }
            case SNAP -> {
                Vector3d m = new Vector3d(s.lead()).lerp(s.grip(), 0.5);
                yield view(s.off(m, lerp(92, 104, k), lerp(20, 24, k), lerp(-30, -24, k), p), m, -0.05 * hand, 42);
            }
            case SECOND -> {
                Vector3d from = s.second() == null ? s.lead() : s.second();
                yield view(s.off(from, lerp(26, 22, k), lerp(13, 11, k), lerp(5, 8, k), e),
                        s.off(s.held(), 0, -4, -22, h), 0, 44);
            }
            case BRAID -> {
                Vector3d m = new Vector3d(middle).lerp(s.held(), 0.4);
                yield view(s.off(m, lerp(-46, -30, k), lerp(30, 24, k), lerp(-58, -50, k), p), s.off(m, 0, -2, 18, p),
                        0, 44);
            }
            case DIES -> {
                // Along her own keel while that lies along the beam: one that tumbles would swing it off into the sky.
                Vector3d keel = new Vector3d(s.ahead()).lerp(s.heldBow(),
                        BeamFilm.ease(0.9, 0.98, s.ahead().dot(s.heldBow()))).normalize();
                Vector3d right = new Vector3d(s.up()).cross(keel);
                right = right.lengthSquared() < 0.01 ? new Vector3d(s.side()) : right.normalize().mul(hand);
                yield view(new Vector3d(s.held()).fma(lerp(-6, 2, k) * h, keel).fma(-lerp(62, 54, k) * h, right)
                        .fma(lerp(14, 18, k) * h, s.up()), new Vector3d(s.held()).fma(-36 * h, keel), 0, 36);
            }
            case REEL -> {
                Vector3d m = new Vector3d(s.lead()).lerp(s.held(), 0.45);
                yield view(s.off(m, lerp(170, 150, k), lerp(20, 26, k), lerp(-30, -10, k), p),
                        s.off(m, 0, 4, lerp(4, -8, k), p), 0, lerp(30, 34, k));
            }
            case TOW -> view(s.off(middle, lerp(-250.5, -215.5, k), lerp(52.5, 37.5, k), lerp(275.3, 250.3, k), b),
                    s.off(middle, lerp(-10.5, -0.5, k), lerp(-12.5, -6.5, k), lerp(30.3, 20.3, k), b), 0, 34);
            case RELEASE -> {
                Vector3d m = new Vector3d(middle).lerp(s.held(), 0.35);
                yield view(s.off(m, lerp(-80, -96, k), lerp(52, 60, k), lerp(96, 110, k), p),
                        s.off(m, 0, -2, lerp(4, 10, k), p), 0, 40);
            }
            case END, HOME_END -> {
                Vector3d between = new Vector3d(middle).lerp(s.held(), 0.5);
                yield view(s.off(between, lerp(-200, -240, k), lerp(70, 90, k), lerp(140, 200, k), b),
                        new Vector3d(middle).lerp(s.held(), 0.55), 0, 40);
            }
            case TRIP -> view(s.off(s.lead(), lerp(-17, -13, k), lerp(10, 8, k), lerp(16, 12, k), e),
                    s.off(s.lead(), 0, 0, 2, e), 0.04 * hand, 38);
            case PUSH_ORDER -> view(s.off(s.lead(), lerp(-30, -24, k), lerp(14, 11, k), lerp(-8, -2, k), e),
                    s.off(s.grip(), 0, -2, 14, h), 0.03 * hand, 50);
            case PUSHING -> {
                Vector3d m = new Vector3d(s.lead()).lerp(s.grip(), 0.55);
                yield view(s.off(m, lerp(-70, -55, k), lerp(10, 16, k), lerp(-10, 10, k), p), s.off(m, 0, 0, 8, p), 0,
                        44);
            }
            case PUSH_FAR -> view(s.off(s.lead(), lerp(-12, -9, k), lerp(17, 15, k), lerp(-8, -12, k), e),
                    s.off(s.grip(), 0, -4, 10, h), 0, lerp(44, 36, k));
            case LET_GO -> {
                Vector3d m = new Vector3d(s.lead()).lerp(s.grip(), 0.6);
                yield view(s.off(m, lerp(60, 75, k), lerp(14, 20, k), lerp(-5, 15, k), p), s.off(s.grip(), 0, 0, 10, p),
                        -0.04 * hand, 46);
            }
            case DRIFTING -> view(s.off(middle, lerp(-300, -340, k), lerp(67, 97, k), lerp(-135, -195, k), b),
                    new Vector3d(middle).lerp(s.held(), 0.6), 0, 40);
            case HOME -> view(s.off(s.held(), lerp(-40, -28, k), lerp(14, 10, k), lerp(55, 40, k), in),
                    new Vector3d(s.held()).lerp(middle, 0.25), 0, 42);
            case NEARING -> {
                Vector3d m = new Vector3d(s.lead()).lerp(s.held(), 0.5);
                yield view(s.off(m, lerp(-80, -60, k), lerp(25, 18, k), lerp(10, 30, k), p), m, 0, 44);
            }
            case DOCKING -> view(s.off(dock, lerp(40, 28, k), lerp(10, 6, k), lerp(60, 42, k), in),
                    new Vector3d(s.held()).lerp(dock, 0.3), -0.03 * hand, 42);
            case DOCKED -> view(s.off(dock, lerp(-22, -18, k), lerp(7, 5, k), lerp(34, 30, k), in),
                    s.off(dock, 0, 0, 8, in), 0, 40);
        };
    }

    /** @return the camera at one of the films' fixed views, which goes where the ships go */
    static View view(Angle angle, Scene s) {
        Vector3d focus = new Vector3d(s.lead()).lerp(s.held(), 0.45);
        double span = s.lead().distance(s.held()) + 0.9 * s.heldLength();
        double e = Math.max(0.5, s.width() / 4.0);
        double h = Math.max(0.2, s.heldLength() / HELD);
        Vector3d axis = new Vector3d(s.grip()).sub(s.lead());
        axis = axis.lengthSquared() < 1e-6 ? new Vector3d(s.ahead()) : axis.normalize();
        return switch (angle) {
            case FILM, SIDE -> {
                double d = Math.max(1.7 * s.heldLength(), span * 1.45);
                yield view(s.off(focus, -1, 0.16, -0.12, d), focus, 0, 44);
            }
            case FRONT -> {
                double d = Math.max(1.7 * s.heldLength(), span * 1.35);
                yield view(s.off(focus, -0.4, -0.02, 1, d), s.off(focus, 0, 8, -25, h), 0, 46);
            }
            case ABOVE -> {
                double d = Math.max(1.9 * s.heldLength(), span * 1.6);
                yield view(s.off(focus, 0.08, 1, -0.3, d), focus, 0, 44);
            }
            case BEHIND -> view(s.off(s.holder(), 60, 245, -260, s.holderLength() / HOLDER),
                    s.off(focus, 0, -8, 25, h), 0, 40);
            case EMITTER -> view(s.off(new Vector3d(s.lead()).fma(-3 * e, axis), -11, 9, 0, e),
                    new Vector3d(s.lead()).fma(30 * e, axis), 0, 52);
            case SECOND_EMITTER -> {
                Vector3d from = s.second() == null ? s.lead() : s.second();
                yield view(s.off(new Vector3d(from).fma(-2 * e, axis), 4, 11, 0, e),
                        new Vector3d(from).fma(30 * e, axis), 0, 54);
            }
            case BOTH -> view(s.off(s.middle(), 0, 13, 74, e), s.off(s.middle(), 0, -4, 8, e), 0, 56);
        };
    }

    /** The fixed views to take in place of a shot that can't be shown, in this order. */
    private static final List<Angle> NEARER = List.of(Angle.EMITTER, Angle.SIDE, Angle.ABOVE, Angle.FRONT,
            Angle.BEHIND);

    /**
     * @param shows whether a camera can be shown from where it is
     * @return the first fixed view that can be, {@link Angle#FILM} when none can
     */
    static Angle nearer(Scene s, Predicate<View> shows) {
        for (Angle each : NEARER) {
            if (shows.test(view(each, s))) {
                return each;
            }
        }
        return Angle.FILM;
    }

    /**
     * What a shot is taken from in this frame when it can't be shown itself. A view once taken is kept, so that the
     * picture does not jump, for as long as it can be shown.
     *
     * @param taken what the last frame was taken from, {@link Angle#FILM} for the shot itself
     * @param film the shot itself in this frame
     * @param shows whether a camera can be shown from where it is
     * @param sees whether nothing stands before it; asked only when a view is chosen
     * @return the view to take, {@link Angle#FILM} for the shot itself
     */
    static Angle instead(Angle taken, View film, Scene s, Predicate<View> shows, Predicate<View> sees) {
        if (shows.test(taken == Angle.FILM ? film : view(taken, s))) {
            return taken;
        }
        Angle free = nearer(s, shows.and(sees));
        return free != Angle.FILM ? free : nearer(s, shows);
    }

    private static View view(Vector3d eye, Vector3d at, double roll, double fov) {
        return new View(eye, at, roll, fov);
    }

    /**
     * The films' hand on the camera.
     *
     * @param view the camera
     * @param amount how much shakes it, about 1.6 as a beam tears
     * @param t the clock, seconds
     * @param calm held still and level
     */
    static View shaken(View view, double amount, double t, boolean calm) {
        if (calm) {
            return new View(view.eye(), view.at(), 0.0, view.fov());
        }
        if (amount <= 0.0) {
            return view;
        }
        double amp = amount * 0.012 * view.eye().distance(view.at());
        Vector3d by = new Vector3d(jolt(t, 1) * amp * 0.6 + drift(t * 2, 1) * amp * 0.25,
                jolt(t, 2) * amp * 0.6 + drift(t * 2, 2) * amp * 0.25, jolt(t, 5) * amp * 0.2);
        return new View(new Vector3d(view.eye()).fma(0.4, by), new Vector3d(view.at()).add(by), view.roll(),
                view.fov());
    }

    private static double jolt(double t, double s) {
        return Math.sin(t * 31 + s) * 0.55 + Math.sin(t * 43.7 + s * 2) * 0.45;
    }

    private static double drift(double t, double s) {
        return Math.sin(t * 1.3 + s) * 0.6 + Math.sin(t * 2.9 + s * 2.3) * 0.3 + Math.sin(t * 5.3 + s * 4.1) * 0.12;
    }
}
