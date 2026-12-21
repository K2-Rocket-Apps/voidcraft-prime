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
            var velocity = new Vector3d(a.v).sub(pose.jump).sub(a.spin.cross(offset, new Vector3d()));
            var delta = new Vector3d(end).sub(offset.set(pose.modelArm).rotate(rotation))
                    .sub(centre).div(dt).sub(velocity).div(.525);
            var change = a.inverse.transform(moment, new Vector3d()).mul(sign);
            var turn = new Quaterniond(a.q);
            var spin = new Vector3d(a.spin);
            var inc = new Quaterniond();
            double half = dt / (2 * COUNT);
            for (int i = 0; i < COUNT; i++) {
                centre.fma(dt / COUNT, velocity.fma(1.0 / COUNT, delta));
                spin.fma(1.0 / COUNT, change);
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
    private final Vector3d relative = new Vector3d();
    private final Axis[] original;
    private final ContactSolver solver;

    ClassicCompression(ContactSolver solver) {
        this.solver = solver;
        original = solver.axes;
    }

    static boolean coasting(Pose pose) {
        return pose.drive != null && pose.drive.scheduled() != null && pose.drive.scheduled().empty();
    }

    // Centre reversal is only an admission hint. Evaluate each pair at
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

    // During a non-routing sweep, an initially separating face either
    // remains separate or limits a sub-metre stroke to its projected
    // closure (the thin-face branch of sweep). Visit the largest bound
    // first. Corner-only and initially embedded contacts use all samples.
    private int bound(TrialCell x, TrialCell y) {
        y.x.sub(x.x, relative);
        int face = -1;
        double gap = -ContactSolver.EPS;
        double sign = 1;
        for (int k = 0; k < 6; k++) {
            var axis = samples[0][k];
            if (axis.slot != k) return -1;
            double d = relative.dot(axis.first);
            double separation = Math.abs(d) - (axis.radius(0, x.size) + axis.radius(3, y.size));
            if (separation >= gap) {
                face = k;
                gap = separation;
                sign = Math.copySign(1, d);
            }
        }
        if (face < 0) return -1;
        int largest = 0;
        for (int i = 0; i < COUNT; i++) {
            var axis = samples[i][face];
            if (axis.slot != face || !axis.first.equals(samples[0][face].first)) return -1;
            position(x, solver.leftBody, left, i);
            position(y, solver.rightBody, right, i);
            double d = sign * y.y.sub(x.y, relative).dot(axis.last);
            double closure = axis.radius(6, x.size) + axis.radius(9, y.size) - d;
            if (closure >= 1) return -1;
            bounds[i] = closure;
            if (closure > bounds[largest]) largest = i;
        }
        return largest;
    }

    private static void position(TrialCell c, Body body, Track track, int i) {
        c.y.set(c.q.c.x() + .5, c.q.c.y() + .5, c.q.c.z() + .5)
                .sub(body.origin).add(c.offset).rotate(track.orientations[i]).add(track.positions[i]);
    }

    void peak(TrialCell x, TrialCell y) {
        int which = COUNT - 1;
        double deepest = 0;
        solver.routing = false;
        int largest = bound(x, y);
        if (largest >= 0) {
            select(x, y, largest);
            if (solver.sweep(x, y) <= 1 && solver.depth > 0) {
                deepest = solver.depth;
                which = largest;
            }
        }
        for (int i = 0; i < COUNT; i++) {
            if (largest >= 0 && (i == largest || bounds[i] <= deepest)) continue;
            select(x, y, i);
            if (solver.sweep(x, y) <= 1 && solver.depth > deepest) {
                deepest = solver.depth;
                which = i;
            }
        }
        solver.routing = true;
        select(x, y, which);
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
