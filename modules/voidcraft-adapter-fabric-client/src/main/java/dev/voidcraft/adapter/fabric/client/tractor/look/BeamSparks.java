package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterSparks.Kind;
import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterSparks.Sprite;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * The lights at a beam's two ends, as the approved films have them (tractor handoff, tb-film.js and tb-modes.js): the
 * flash and rings as it fires, the flash, ring and sparks where it lands, the seams of the held hull lighting up, the
 * rings a push sends out, the burst where it tears and the ring where it is let go. Sizes are the film's metres,
 * against its beam: 1.9 m wide where it leaves and 7.6 m where it holds. Pure.
 *
 * @param sprites the small lights
 * @param shines what lights the hulls round it
 */
record BeamSparks(List<Sprite> sprites, List<Shine> shines) {

    /** How long after a beam's end the last of them is out, seconds. */
    static final double LASTS = 1.6;

    private static final Vector3d BLUE = new Vector3d(0.32, 0.58, 1.0);
    private static final Vector3d AMBER = new Vector3d(1.0, 0.55, 0.2);
    private static final Vector3d WHITE = new Vector3d(1.0);
    /** How much of a flash is left for a viewer who asked for calm. */
    private static final double CALM = 0.33;

    /**
     * A light on the hulls: a point, or a line where {@code from} is not {@code to}.
     *
     * @param from where it begins, as the beam's own ends are placed
     * @param to where it ends
     * @param reach where it is down to half, metres
     * @param colour its colour
     * @param strength how bright it is
     * @param grip the light in the held hull's seams, when this is where she is held
     */
    record Shine(Vector3d from, Vector3d to, double reach, Vector3d colour, double strength, @Nullable Grip grip) {
    }

    /**
     * The held hull's seams.
     *
     * @param front how far the light has run out from the grip, metres
     * @param power how bright it is
     * @param wave how bright its front is against the rest, none once it has stopped
     */
    record Grip(double front, double power, double wave) {
    }

    /**
     * @param from where the beam leaves its emitter
     * @param to where it holds
     * @param width how wide it is
     * @param mode what it does
     * @param age seconds since it began to reach out
     * @param ended seconds since it ended, under 0 while it holds
     * @param snapped whether it was torn
     * @param strain 0 to 1
     * @param t the clock of what moves by itself, seconds
     * @param calm no bursts and no flicker
     */
    static BeamSparks of(Vector3d from, Vector3d to, BeamFilm.Width width, TractorMode mode, double age, double ended,
            boolean snapped, double strain, double t, boolean calm) {
        Film film = new Film(from, to, width.emitter() / 1.9, width.grip() / 7.6, calm);
        Vector3d colour = new Vector3d(BLUE).lerp(AMBER, strain);
        if (ended >= LASTS) {
            return new BeamSparks(List.of(), List.of());
        }
        if (ended >= 0.0 && snapped) {
            film.torn(ended);
        } else {
            film.mouth(mode, age, ended, colour);
            if (ended < 0.0) {
                film.fires(age);
                film.lands(age, colour, t);
                if (mode == TractorMode.PUSH && age > BeamFilm.REACH) {
                    film.pushes(t);
                }
            } else {
                film.letGo(mode, ended);
            }
        }
        film.grips(age, ended, snapped, colour);
        return new BeamSparks(film.sprites, film.shines);
    }

    /** One beam's lights as they are put together. */
    private static final class Film {
        private final List<Sprite> sprites = new ArrayList<>();
        private final List<Shine> shines = new ArrayList<>();
        private final Vector3d from;
        private final Vector3d to;
        private final Vector3d out;
        private final Vector3d back;
        private final double root;
        private final double hold;
        private final boolean calm;

        private Film(Vector3d from, Vector3d to, double root, double hold, boolean calm) {
            this.from = from;
            this.to = to;
            this.out = new Vector3d(to).sub(from).normalize();
            this.back = new Vector3d(out).negate();
            this.root = root;
            this.hold = hold;
            this.calm = calm;
        }

        private static Vector3d off(Vector3d at, Vector3d way, double far) {
            return new Vector3d(way).mul(far).add(at);
        }

        private void sprite(Kind kind, Vector3d at, double size, Vector3d colour, double strength,
                @Nullable Vector3d facing, double stretch) {
            sprites.add(new Sprite(kind, at, null, size, colour.x, colour.y, colour.z, strength, facing, stretch));
        }

        private void glow(Vector3d at, double size, Vector3d colour, double strength) {
            sprite(Kind.GLOW, at, size, colour, strength, null, 1.0);
        }

        private double flash(double strength) {
            return calm ? strength * CALM : strength;
        }

        private void flare(Vector3d at, double size, Vector3d colour, double strength, double stretch) {
            if (!calm) {
                sprite(Kind.FLARE, at, size, colour, strength, null, stretch);
            }
        }

        private void shine(Vector3d at, double reach, Vector3d colour, double strength) {
            if (strength > 0.01) {
                shines.add(new Shine(at, at, reach, colour, strength, null));
            }
        }

        private void streak(Vector3d at, Vector3d way, double tail, double wide, double red, double green, double blue,
                double strength) {
            sprites.add(new Sprite(Kind.STREAK, off(at, way, -tail), at, wide, red, green, blue, strength));
        }

        /** Where it leaves: lit for as long as there is any of it. */
        private void mouth(TractorMode mode, double age, double ended, Vector3d colour) {
            double left = Math.pow(BeamFilm.ease(0.0, BeamFilm.REACH, age), 1.3);
            if (ended >= 0.0) {
                left *= 1.0 - BeamFilm.ease(0.0, mode == TractorMode.PUSH ? 0.2 : BeamFilm.RELEASE, ended);
            }
            if (left <= 0.0) {
                return;
            }
            double burst = 1.0 + 1.5 * Math.exp(-age * 2.5);
            Vector3d at = off(from, out, 0.4 * root);
            glow(at, 3.2 * burst * left * root, new Vector3d(colour).lerp(WHITE, 0.35), 0.9 * left);
            flare(at, 0.8 * burst * left * root, colour, 0.7 * left, 10.0);
            shine(off(from, out, 2.0 * root), 7.0 * root, colour, 4.0 * left);
            // The beam itself lights what it runs past.
            double power = BeamFilm.ease(0.0, 0.25, age)
                    * (1.0 + (calm ? 0.4 : 1.6) * Math.exp(-3.2 * Math.max(0.0, age - BeamFilm.REACH)));
            Vector3d end = new Vector3d(from).lerp(to, mode == TractorMode.PUSH && ended >= 0.0 ? 1.0 : left);
            shines.add(new Shine(new Vector3d(from), end, 13.0 * root, colour, 1.2 * power * left, null));
        }

        private void fires(double q) {
            if (q >= 1.2) {
                return;
            }
            Vector3d at = off(from, out, root);
            glow(at, (5.0 + q * 18.0) * root, new Vector3d(0.6, 0.82, 1.0), flash(1.3 * Math.exp(-q * 7.0)));
            sprite(Kind.RING, off(from, out, 1.2 * root), (2.0 + q * 40.0) * root, new Vector3d(0.5, 0.75, 1.0),
                    flash(1.6 * Math.exp(-q * 3.0)), out, 1.0);
            sprite(Kind.WAVE, at, (3.0 + q * 50.0) * root, new Vector3d(0.6, 0.8, 1.0),
                    flash(1.2 * Math.exp(-q * 2.5)), out, 1.0);
            flare(at, 2.0 * Math.exp(-q * 3.0) * root, new Vector3d(0.5, 0.75, 1.0), 1.4 * Math.exp(-q * 4.0), 18.0);
            shine(off(from, out, 3.0 * root), 14.0 * root, new Vector3d(0.45, 0.7, 1.0),
                    flash(4.0 * Math.exp(-q * 6.0)));
        }

        private void lands(double age, Vector3d colour, double t) {
            if (age > 0.5) {
                glow(off(to, back, 0.8 * hold), 3.0 * hold, colour, 0.16 + (calm ? 0.0 : 0.06 * Math.sin(t * 9.0)));
                shine(off(to, back, 3.0 * hold), 9.0 * hold, colour, 2.0);
            }
            double la = age - BeamFilm.REACH;
            if (la <= 0.0 || la >= 2.2) {
                return;
            }
            glow(off(to, back, hold), (4.0 + la * 10.0) * hold, new Vector3d(colour).lerp(WHITE, 0.5),
                    flash(1.6 * Math.exp(-la * 3.5)));
            sprite(Kind.WAVE, off(to, back, 0.6 * hold), (2.0 + la * 38.0) * hold, new Vector3d(0.6, 0.8, 1.0),
                    flash(Math.exp(-la * 1.7)), back, 1.0);
            sprite(Kind.RING, off(to, back, 0.5 * hold), (1.0 + la * 24.0) * hold, colour,
                    flash(1.4 * Math.exp(-la * 2.2)), back, 1.0);
            shine(off(to, back, 2.0 * hold), 18.0 * hold, new Vector3d(0.4, 0.65, 1.0),
                    flash(5.0 * Math.exp(-la * 4.0)));
            if (calm) {
                return;
            }
            for (int i = 0; i < 18; i++) {
                Vector3d way = new Vector3d(GravitonPose.chance(i * 3 + 1) - 0.5, GravitonPose.chance(i * 7 + 1) - 0.5,
                        GravitonPose.chance(i * 11 + 1) - 0.5).mul(1.6).add(back).normalize();
                double far = la * (14.0 + GravitonPose.chance(i) * 26.0);
                streak(off(to, way, far * hold), way, (2.0 + far * 0.15) * hold, 0.09 * hold, 1.0, 0.85, 0.6,
                        2.2 * Math.exp(-la * 1.6));
            }
        }

        private void pushes(double t) {
            double length = to.distance(from);
            Vector3d colour = new Vector3d(0.5, 0.78, 1.0);
            for (int i = 0; i < 2; i++) {
                double u = t * 0.7 + i * 0.5;
                u -= Math.floor(u);
                // From the measure of the one end to that of the other.
                double size = root + (hold - root) * u;
                sprite(Kind.RING, off(from, out, length * u), (2.2 + u * 5.0) * size, colour,
                        0.9 * Math.sin(u * Math.PI), out, 1.0);
                glow(off(from, out, length * u), (2.0 + u * 2.0) * size, colour, 0.35 * Math.sin(u * Math.PI));
            }
        }

        private void letGo(TractorMode mode, double q) {
            if (mode == TractorMode.PUSH) {
                Vector3d colour = new Vector3d(0.6, 0.85, 1.0);
                sprite(Kind.WAVE, to, (3.0 + q * 40.0) * hold, colour, flash(1.2 * Math.exp(-q * 2.5)), out, 1.0);
                glow(to, (6.0 + q * 16.0) * hold, colour, flash(1.2 * Math.exp(-q * 5.0)));
                shine(to, 20.0 * hold, new Vector3d(0.45, 0.7, 1.0), flash(4.0 * Math.exp(-q * 4.0)));
                return;
            }
            if (q < 1.4) {
                Vector3d colour = new Vector3d(0.6, 0.8, 1.0);
                glow(off(from, out, 0.4 * root), (3.0 + q * 10.0) * root, colour, flash(1.6 * Math.exp(-q * 3.0)));
                sprite(Kind.WAVE, off(from, out, 0.5 * root), (2.0 + q * 30.0) * root, colour,
                        flash(Math.exp(-q * 2.0)), out, 1.0);
            }
        }

        private void torn(double q) {
            Vector3d at = new Vector3d(from).lerp(to, 0.5);
            double size = Math.sqrt(root * hold);
            // Past the film's cut they go out instead of being cut off.
            double left = 1.0 - BeamFilm.ease(LASTS - 0.5, LASTS, q);
            glow(at, (6.0 + q * 24.0) * size, new Vector3d(1.0, 0.75, 0.4), flash(1.8 * Math.exp(-q * 6.0)) * left);
            sprite(Kind.WAVE, at, (3.0 + q * 70.0) * size, new Vector3d(1.0, 0.8, 0.6),
                    flash(1.3 * Math.exp(-q * 3.0)) * left, null, 1.0);
            flare(at, 2.4 * Math.exp(-q * 3.0) * size, new Vector3d(1.0, 0.7, 0.4), 2.0 * Math.exp(-q * 4.0) * left,
                    14.0);
            shine(at, 30.0 * size, new Vector3d(1.0, 0.6, 0.3), flash(6.0 * Math.exp(-q * 4.0)) * left);
            if (calm) {
                return;
            }
            for (int i = 0; i < 40; i++) {
                Vector3d way = new Vector3d(GravitonPose.chance(i * 3.1) - 0.5, GravitonPose.chance(i * 7.7) - 0.5,
                        GravitonPose.chance(i * 1.3) - 0.5).normalize();
                double far = q * (18.0 + GravitonPose.chance(i * 9) * 50.0);
                streak(off(at, way, far * size), way, (2.5 + far * 0.12) * size, 0.13 * size, 1.0, 0.75, 0.4,
                        2.6 * Math.exp(-q * 2.2) * left);
            }
        }

        private void grips(double age, double ended, boolean snapped, Vector3d colour) {
            double la = age - BeamFilm.REACH;
            double there = BeamFilm.ease(BeamFilm.REACH, BeamFilm.REACH + 0.13, age);
            if (ended >= 0.0) {
                there *= 1.0 - BeamFilm.ease(0.0, snapped ? 0.5 : 1.1, ended);
            }
            if (la <= 0.0 || there <= 0.0) {
                return;
            }
            double power = there * (1.0 + (calm ? 0.0 : 0.6 * Math.exp(-la * 1.8)));
            shines.add(new Shine(new Vector3d(to), new Vector3d(to), 9.0 * hold, colour, 0.0,
                    new Grip(Math.min(46.0, 26.0 * la) * Math.min(1.5, Math.max(hold, 0.35)), power,
                            1.0 - BeamFilm.ease(36.0, 46.0, 26.0 * la))));
        }
    }
}
