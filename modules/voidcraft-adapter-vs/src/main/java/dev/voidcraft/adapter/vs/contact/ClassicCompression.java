package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.ContactSolver.Axis;
import dev.voidcraft.adapter.vs.contact.ContactSolver.Pose;
import dev.voidcraft.adapter.vs.contact.ContactSolver.TrialCell;
import dev.voidcraft.adapter.vs.contact.Manifold.Body;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Evaluate the same single constant reaction at each of Classic's integration samples. */
final class ClassicCompression {
    static final int COUNT = 20;

    private static final class Track {
        final Vector3d[] positions = new Vector3d[COUNT];
        final Quaterniond[] orientations = new Quaterniond[COUNT];
        final Vector3d end = new Vector3d();
        final Quaterniond rotation = new Quaterniond();

        Track() {
            for (int i = 0; i < COUNT; i++) {
                positions[i] = new Vector3d();
                orientations[i] = new Quaterniond();
            }
        }

        void predict(Body a, Pose pose, Vector3d moment, double sign, double dt) {
            end.set(pose.p);
            rotation.set(pose.rot);
            // The native centre follows a parabola. The survivor centre also
            // travels on a rotating arm. Its velocity includes a rebase jump.
            var offset = new Vector3d(pose.modelArm).rotate(a.q);
            var centre = new Vector3d(a.p).sub(offset);
            var velocity = pose.incoming();
            var delta = new Vector3d(end).sub(offset.set(pose.modelArm).rotate(rotation))
                    .sub(centre).div(dt).sub(velocity).div(.525);
            var change = a.inverse.transform(moment, new Vector3d()).mul(sign);
            var turn = new Quaterniond(a.q);
            var spin = new Vector3d(pose.drive.initialSpin());
            var inc = new Quaterniond();
            double half = dt / (2 * COUNT);
            for (int i = 0; i < COUNT; i++) {
                centre.fma(dt / COUNT, velocity.fma(1.0 / COUNT, delta));
                var external = pose.drive.scheduled().torque(turn).mul(dt / pose.drive.inertia());
                spin.fma(1.0 / COUNT, external.add(change));
                inc.set(spin.x * half, spin.y * half, spin.z * half, 1).normalize();
                turn.premul(inc);
                spin.mul(inc.w);
                positions[i].set(pose.modelArm).rotate(turn).add(centre);
                orientations[i].set(turn);
            }
        }

        void apply(Pose pose, int i) {
            pose.p.set(i < 0 ? end : positions[i]);
            pose.rot.set(i < 0 ? rotation : orientations[i]);
            for (int h = 0; h < 3; h++) pose.end[h].zero().setComponent(h, 1).rotate(pose.rot);
        }
    }

    private final Track left = new Track(), right = new Track();
    private final Axis[][] samples = new Axis[COUNT][36];
    private final int[] directions = new int[COUNT];
    private final double[] bounds = new double[COUNT];
    private double window;
    private double peakBound;
    private final Axis[] original;
    private final ContactSolver solver;

    ClassicCompression(ContactSolver solver) {
        this.solver = solver;
        original = solver.axes;
    }

    static boolean scheduled(Pose pose) {
        return pose.measured && pose.drive != null && pose.drive.scheduled() != null;
    }

    // The closest centre pose helps find candidates. Evaluate each pair at
    // its own maximum because different parts turn at different times.
    int predict(Vector3d ma, Vector3d mb, double dt) {
        left.predict(solver.leftBody, solver.u, ma, -1, dt);
        right.predict(solver.rightBody, solver.v, mb, 1, dt);
        int closest = COUNT - 1;
        double gap = left.end.distanceSquared(right.end);
        for (int i = 0; i < COUNT - 1; i++) {
            double d = left.positions[i].distanceSquared(right.positions[i]);
            if (d < gap) {
                closest = i;
                gap = d;
            }
        }
        return closest;
    }

    private void orient(int i) {
        left.apply(solver.u, i);
        right.apply(solver.v, i);
    }

    void candidates(Body a, Body b, int closest) {
        solver.pairs(a, b);
        orient(closest);
        solver.pairs(a, b);
        // Freeze the separating axes once per orientation, independent
        // of how many pairs share it. The grid overwrites its vectors.
        for (int i = 0; i < COUNT; i++) {
            orient(i);
            solver.grid.axes(solver.u.rot, solver.v.rot);
            solver.axes = samples[i];
            solver.prepare();
            directions[i] = solver.directions;
            for (int k = 0; k < solver.directions; k++) {
                var axis = solver.axes[k];
                axis.first = new Vector3d(axis.first);
                axis.last = new Vector3d(axis.last);
            }
        }
    }

    private static void position(TrialCell c, Body body, Pose pose) {
        c.y.set(c.q.c.x() + .5, c.q.c.y() + .5, c.q.c.z() + .5)
                .sub(body.origin).add(c.offset).rotate(pose.rot).add(pose.p);
    }

    private void select(TrialCell x, TrialCell y, int i) {
        orient(i);
        solver.axes = samples[i];
        solver.directions = directions[i];
        solver.bearingCount = 0;
        position(x, solver.leftBody, solver.u);
        position(y, solver.rightBody, solver.v);
    }

    // Rank by the common stroke along the two loaded local axes. Two
    // nearby poses can have the same normal overlap but different lever
    // angles. The material solve still splits the stroke by resistance.
    void peak(TrialCell x, TrialCell y) {
        int peak = COUNT - 1;
        double deepest = 0;
        solver.routing = false;
        for (int i = 0; i < COUNT; i++) {
            select(x, y, i);
            bounds[i] = 0;
            if (solver.sweep(x, y) > 1) continue;
            var n = solver.normal;
            double a = x.span(x.face(n, solver.u.end), n, solver.u);
            double b = y.span(y.face(n, solver.v.end), n, solver.v);
            bounds[i] = solver.depth / (a + b);
            if (bounds[i] > deepest) {
                peak = i;
                deepest = bounds[i];
            }
        }
        solver.routing = true;
        select(x, y, peak);
        // Interpolate time only. Quantizing the loaded duration to the
        // winning sample makes the impulse discontinuous at a tie. Keep
        // geometry at the actual sample and verify every survivor later.
        double time = peak + 1;
        if (peak > 0 && peak + 1 < COUNT) {
            double rise = deepest - bounds[peak - 1];
            double fall = deepest - bounds[peak + 1];
            if (rise + fall > 0) time += .5 * (rise - fall) / (rise + fall);
        }
        peakBound = deepest;
        window = time / COUNT;
    }

    // An interior peak can be followed by withdrawal. A stroke reduced
    // for a sliding edge must still clear the measured bearing plane there.
    // For a through sweep neither body necessarily rests on that plane.
    double stroke(TrialCell x, TrialCell y, double exit, double swept) {
        if (window >= 1 || exit < 1) return swept;
        var n = solver.normal;
        double gap = Math.abs(n.dot(y.y.sub(x.y, solver.delta)));
        return Math.max(swept, x.radius(n, solver.u.end) + y.radius(n, solver.v.end) - gap);
    }

    // A side edge may reach the other hull after a frontal peak. Re-sweep
    // only against the surviving, already shortened pieces at the endpoint.
    boolean revisitEndpoint() {
        return window < 1 && bounds[COUNT - 1] > 0;
    }

    void endpoint(TrialCell x, TrialCell y) {
        window = 1;
        select(x, y, COUNT - 1);
    }

    // In the quadratic reload range the local work is proportional to
    // indentation squared. Keep the persistent compression over the entire
    // face. Integrate the transient wedge max(d - a*x - b*y, 0) above it
    // over the unit square. Use normalized lengths to avoid subtracting
    // nearly equal powers when a tangent is nearly parallel.
    static double wedge(double peak, double floor, double a, double b) {
        if (floor >= peak) return 1;
        double d = peak - floor;
        double h = Math.max(a, b) / d, w = Math.min(a, b) / d;
        double first, second;
        if (h + w <= 1) {
            first = 1 - .5 * (h + w);
            second = first * first + (h * h + w * w) / 12;
        } else if (w >= 1) {
            first = 1 / (6 * h * w);
            second = first / 2;
        } else {
            first = (1 - w + w * w / 3) / (2 * h);
            second = (1 - 1.5 * w + w * w - .25 * w * w * w) / (3 * h);
            if (h < 1) {
                double r = 1 - h;
                double cap = r * r * r / (6 * h * w);
                first -= cap;
                second -= .5 * cap * r;
            }
        }
        return (floor * floor + d * (2 * floor * first + d * second)) / (peak * peak);
    }

    double pressureFraction(TrialCell x, int i, TrialCell y, int j, double stroke) {
        if (window >= 1 || bounds[COUNT - 1] >= peakBound) return 1;
        // A separating axis is a face normal or a cross product of two
        // edges. In either case at most two tangent projections contribute.
        var n = solver.normal;
        double a = 0, b = 0;
        for (int k = 0; k < 3; k++) {
            double first = k == i ? 0 : Math.abs(n.dot(solver.u.end[k]) * x.size.get(k));
            double second = k == j ? 0 : Math.abs(n.dot(solver.v.end[k]) * y.size.get(k));
            b = Math.max(b, Math.min(a, first));
            a = Math.max(a, first);
            b = Math.max(b, Math.min(a, second));
            a = Math.max(a, second);
        }
        return wedge(stroke, stroke * bounds[COUNT - 1] / peakBound, a, b);
    }

    double loadedFraction(double span) {
        return Math.max(1.0 / COUNT, window * span);
    }

    void place(int i) {
        orient(i);
        solver.axes = original;
        solver.grid.axes(solver.u.rot, solver.v.rot);
        solver.prepare();
        for (var c : solver.active) {
            if (c.q.c.side() == 0) position(c, solver.leftBody, solver.u);
            else position(c, solver.rightBody, solver.v);
        }
    }
}
