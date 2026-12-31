package dev.voidcraft.adapter.fabric.client.tractor.look;

import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * How the Graviton emitter stands at one moment: the approved page's {@code emitterE} (tractor handoff, em.js), number
 * for number. One emitter is one unit wide and stands on y = 0, facing up. Pure.
 *
 * <p>Its lamps light, four clamp arms unfold, a field flickers on round a black core and an accretion ring spins up. It
 * goes from blue to amber with strain and heat, and red when it trips, when the field pops.
 *
 * @param parts what to draw of the model, and where
 * @param field the field round the core, or null when there is none
 * @param core the middle of the core
 * @param radius how far from it the beam begins
 * @param colour the light of the moment
 * @param lens how brightly its lamps burn
 * @param tips where lightning leaves its four arms
 */
record GravitonPose(List<Part> parts, @Nullable Field field, Vector3d core, double radius, Vector3d colour,
        double lens, List<Vector3d> tips) {

    private static final Vector3d BLUE = new Vector3d(0.42, 0.72, 1.0);
    private static final Vector3d AMBER = new Vector3d(1.0, 0.55, 0.2);
    private static final Vector3d RED = new Vector3d(1.0, 0.25, 0.15);
    private static final Vector3d UP = new Vector3d(0.0, 1.0, 0.0);

    /**
     * What the emitter is doing.
     *
     * @param open 0 shut to 1 open; it springs a little past 1 as it trips
     * @param sinceOpened seconds since it began to open, under 0 when it did not
     * @param quick whether it opens in 0.9 s instead of 1.8 s
     * @param charging whether it charges
     * @param charge 0 to 1
     * @param beam whether its beam is out
     * @param warm whether it is still warm from the last one
     * @param strain 0 to 1
     * @param heat 0 to 900
     * @param sinceTripped seconds since it tripped, under 0 when it did not
     * @param noPower whether the ship's power is gone
     * @param flicker how much of its light there is, 0 to 1
     */
    record State(double open, double sinceOpened, boolean quick, boolean charging, double charge, boolean beam,
            boolean warm, double strain, double heat, double sinceTripped, boolean noPower, double flicker) {

        /** Nobody uses it. */
        static final State SHUT = new State(0.0, -1.0, false, false, 0.0, false, false, 0.0, 0.0, -1.0, false, 1.0);

        boolean tripped() {
            return sinceTripped >= 0.0;
        }

        private boolean busy() {
            return charging || beam;
        }
    }

    /**
     * One part of the model.
     *
     * @param name its name in the model
     * @param at where it is
     * @param light how much of its own light it gives
     * @param takesColour whether the light of the moment is its light
     */
    record Part(String name, Matrix4f at, double light, boolean takesColour) {
    }

    /**
     * @param centre its middle
     * @param radii how far it reaches along each axis
     * @param colour its colour
     * @param strength how much of it there is
     */
    record Field(Vector3d centre, Vector3d radii, Vector3d colour, double strength) {
    }

    /** How fast the ring turns, radians a second. */
    static double spin(State state) {
        return state.charging() ? 3.0 + state.charge() * 14.0 : state.busy() ? 5.0 : 1.2;
    }

    /**
     * @param state what it is doing
     * @param t the clock, seconds
     * @param turned how far the ring has turned, radians: {@link #spin} added up, so that it never jumps
     */
    static GravitonPose of(State state, double t, double turned) {
        double open = Math.min(state.open(), 1.0);
        double lasts = state.quick() ? 0.9 : 1.8;
        double out = state.sinceOpened() >= 0.0 && state.sinceOpened() < lasts && state.open() > 0.0
                ? clamp(state.sinceOpened() / lasts) : open;
        double lamps = BeamFilm.ease(0.0, 0.25, out);
        double arms = BeamFilm.ease(0.15, 0.55, out);
        double bubble = BeamFilm.ease(0.4, 0.8, out) * (state.noPower() ? open : 1.0);
        double disk = BeamFilm.ease(0.55, 0.9, out);
        double lens = lens(state, t);
        double flicker = state.flicker();
        double hot = clamp((state.heat() - 500.0) / 400.0);
        Vector3d colour = state.tripped() ? new Vector3d(RED)
                : new Vector3d(BLUE).lerp(AMBER, clamp(state.strain() * 0.9 + hot * 0.5));
        Vector3d core = new Vector3d(0.0, 0.34 + 0.1 * BeamFilm.ease(0.6, 1.0, out), 0.0);

        List<Part> parts = new ArrayList<>();
        parts.add(new Part("E_body", new Matrix4f(), (0.25 + 0.6 * lamps) * flicker, true));
        double thrown = 0.4 + (state.tripped() ? 0.1 * Math.exp(-state.sinceTripped() * 2.0) : 0.0);
        double sag = state.noPower() ? 0.12 * (1.0 - open) : 0.0;
        List<Vector3d> tips = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            double x = i < 2 ? 1.0 : -1.0;
            double z = i % 2 == 0 ? 1.0 : -1.0;
            Vector3d hinge = new Vector3d(x * 0.39, 0.22, z * 0.39);
            Vector3d folded = new Vector3d(x * 0.07, 0.34, z * 0.07);
            Vector3d raised = new Vector3d(x, 0.45, z).normalize().mul(thrown).add(core);
            Vector3d tip = folded.lerp(raised, arms).sub(0.0, sag, 0.0);
            Vector3d elbow = new Vector3d(hinge).lerp(tip, 0.5).add(0.0, 0.1 + 0.06 * arms, 0.0)
                    .add(new Vector3d(x, 0.0, z).normalize().mul(0.04));
            Vector3d end = new Vector3d(core).sub(tip).normalize().mul(0.07).add(tip);
            parts.add(new Part("E_upper", between(hinge, elbow, 0.21), 0.5, true));
            parts.add(new Part("E_fore", between(elbow, tip, 0.2), (0.3 + lens * 0.7) * flicker * lamps, true));
            tips.add(new Vector3d(tip).lerp(end, 0.04 / 0.07));
            parts.add(new Part("E_tip", between(tip, end, 0.07), (0.4 + lens * 1.4) * flicker * arms, true));
        }
        Quaterniond rolling = new Quaterniond().rotateY(t * 0.6).rotateAxis(0.955, new Vector3d(1, 0, 1).normalize());
        parts.add(new Part("E_core", new Matrix4f().translation((float) core.x, (float) core.y, (float) core.z)
                .rotate(rolling.get(new org.joml.Quaternionf())), 0.0, false));
        if (disk > 0.0) {
            Quaterniond tilt = new Quaterniond().rotateAxis(0.35 + state.strain() * 0.3 * Math.sin(t * 9.0),
                    new Vector3d(1.0, 0.0, 0.3).normalize());
            double wide = (0.17 + 0.03 * bubble) / 0.17;
            parts.add(ring("E_disk", core, tilt, -turned, wide, disk, (0.5 + lens * 1.4) * disk * flicker * 0.6));
            parts.add(ring("E_inner", core, tilt, turned * 1.3, wide, disk, (0.3 + lens) * disk * flicker));
        }
        double beat = state.charging() ? 0.04 * Math.sin(t * (8.0 + state.charge() * 20.0)) * state.charge() : 0.0;
        double radius = (0.1 + 0.2 * bubble) * (1.0 + beat);
        return new GravitonPose(List.copyOf(parts), field(state, t, out, bubble, lens, core, radius, colour), core,
                radius, colour, lens, List.copyOf(tips));
    }

    private static @Nullable Field field(State state, double t, double out, double bubble, double lens, Vector3d core,
            double radius, Vector3d colour) {
        double pop = state.tripped() ? Math.exp(-state.sinceTripped() * 9.0) : 0.0;
        double catching = out < 0.82 && out > 0.38 && state.sinceOpened() >= 0.0
                ? 0.4 + (chance(Math.floor(t * 30.0)) > 0.35 ? 0.6 : 0.0) : 1.0;
        double strength = state.tripped() ? pop * 2.5 : bubble * catching * (0.55 + 0.45 * lens) * state.flicker();
        if (strength <= 0.01) {
            return null;
        }
        double wobble = state.strain() * 0.18;
        return new Field(new Vector3d(core), new Vector3d(1.0 + wobble * Math.sin(t * 17.0),
                1.0 - wobble * 0.6 * Math.sin(t * 17.0 + 1.0), 1.0 + wobble * Math.cos(t * 13.0))
                .mul(radius * (1.0 + pop * 0.6)), new Vector3d(colour), strength);
    }

    private static double lens(State state, double t) {
        if (state.tripped()) {
            return 0.0;
        }
        return state.flicker() * (0.25 + (state.charging() ? state.charge() * state.charge() * 2.4 : 0.0)
                + (state.beam() ? 1.0 : 0.0) + (state.warm() ? 0.5 + 0.2 * Math.sin(t * 9.0) : 0.0));
    }

    /** A part that lies along its own y from one point to another, stretched to reach. */
    private static Matrix4f between(Vector3d from, Vector3d to, double length) {
        Vector3d y = new Vector3d(to).sub(from);
        double far = y.length();
        y.div(far);
        Vector3d x = new Vector3d(UP).cross(y);
        x = x.length() < 1e-4 ? new Vector3d(1.0, 0.0, 0.0) : x.normalize();
        Vector3d z = new Vector3d(x).cross(y);
        double k = far / length;
        return new Matrix4f((float) x.x, (float) x.y, (float) x.z, 0.0f, (float) (y.x * k), (float) (y.y * k),
                (float) (y.z * k), 0.0f, (float) z.x, (float) z.y, (float) z.z, 0.0f, (float) from.x, (float) from.y,
                (float) from.z, 1.0f);
    }

    private static Part ring(String name, Vector3d core, Quaterniond tilt, double turned, double wide, double high,
            double light) {
        Quaterniond at = new Quaterniond(tilt).rotateY(turned);
        return new Part(name, new Matrix4f().translation((float) core.x, (float) core.y, (float) core.z)
                .rotate(at.get(new org.joml.Quaternionf())).scale((float) wide, (float) high, (float) wide), light,
                false);
    }

    /** The page's own even chance of a whole number. */
    static double chance(double n) {
        double s = Math.sin(n * 127.1 + 311.7) * 43758.5453;
        return s - Math.floor(s);
    }

    private static double clamp(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
