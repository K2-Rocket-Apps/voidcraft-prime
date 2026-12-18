package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Manifold.*;

import java.util.Map;
import org.joml.Matrix3d;
import org.joml.Vector3d;

/**
 * Classic scalar-inertia accounting. Track the linear and rotational kinetic energy
 * exported by failed material separately from the solver's material work.
 * The host retains linear velocity and spin at a mass update. The flux below
 * uses that convention without resolving individual debris trajectories.
 */
final class ShedMass {
    private final int side;
    private final Map<ContactMaterial.Cell, Double> mass;
    final Vector3d momentum = new Vector3d(), angular = new Vector3d();
    double energy;
    int lost;
    private int observed;
    private ContactSolver owner;

    ShedMass(int side, Map<ContactMaterial.Cell, Double> mass) {
        if (side != 0 && side != 1) throw new IllegalArgumentException("invalid side");
        this.side = side;
        // Freeze the measured mass by survey identity across preflight and publication.
        this.mass = new java.util.IdentityHashMap<>();
        mass.forEach((cell, kg) -> {
            if (cell.side() == side) this.mass.put(cell, kg);
        });
    }

    private static final class Loss {
        final Vector3d first = new Vector3d(), r = new Vector3d(), shift = new Vector3d();
        double kg, moment, remaining, inertia;
        int count;

        boolean add(Body body, ContactMaterial.Cell cell, ShedMass source) {
            Double dm = source.mass.get(cell);
            if (dm == null || !(dm > 0 && Double.isFinite(dm))) return false;
            r.set(cell.x() + .5, cell.y() + .5, cell.z() + .5).sub(body.origin);
            first.fma(dm, r);
            kg += dm;
            // One third of the trace of a unit cube's inertia about the old origin.
            moment += dm * (1. / 6 + 2. / 3 * r.lengthSquared());
            count++;
            return true;
        }

        boolean finish(Body body) {
            if (count == 0) return true;
            remaining = body.mass - kg;
            if (!(remaining > 0 && Double.isFinite(remaining))) return false;
            first.div(-remaining, shift);
            moment += 2. / 3 * remaining * shift.lengthSquared();
            inertia = body.I.m00() - moment;
            return inertia > 0 && Double.isFinite(inertia) && shift.isFinite();
        }
    }

    // A two-survivor host command cannot represent a vanished body. Reject
    // this path before publication so terminal cases can use separate handling.
    static boolean check(ContactSolver solver, ContactSolver.Cuts cuts, ContactSolver.CutCheck permit,
            Body a, Body b, ShedMass left, ShedMass right) {
        if (left.side != 0 || right.side != 1 || !left.current(solver) || !right.current(solver)) return false;
        var first = new Loss();
        var second = new Loss();
        return cuts.check((cell, prior, remaining) -> permit.allow(cell, prior, remaining)
                && (remaining != 0 || (cell.side() == 0
                        ? first.add(a, cell, left)
                        : second.add(b, cell, right)))) && first.finish(a) && second.finish(b);
    }

    private boolean current(ContactSolver solver) {
        return (owner == null || owner == solver) && observed == solver.receiptCount();
    }

    Body update(Body body, ContactSolver solver) {
        if (owner == null) owner = solver;
        if (owner != solver) throw new IllegalArgumentException("wrong contact history");
        int end = solver.receiptCount();
        if (observed == end) return body;
        var loss = new Loss();
        for (int i = observed; i < end; i++) {
            var cell = solver.failure(i);
            if (cell.side() == side && !loss.add(body, cell, this))
                throw new IllegalArgumentException("bad voxel mass");
        }
        if (!loss.finish(body)) throw new IllegalStateException("invalid surviving mass or inertia");
        if (loss.count == 0) {
            observed = end;
            return body;
        }
        double kg = loss.kg, moment = loss.moment;
        var nextOrigin = body.origin.add(loss.shift, new Vector3d());
        var position = body.p.add(loss.shift.rotate(body.q), new Vector3d());
        // First moment of the outgoing material about the world's origin.
        var exported = loss.first.rotate(body.q).fma(kg, body.p);
        momentum.fma(kg, body.v);
        angular.add(exported.cross(body.v)).fma(moment, body.spin);
        energy += .5 * (kg * body.v.lengthSquared() + moment * body.spin.lengthSquared());
        lost += loss.count;
        observed = end;
        return new Body(position, nextOrigin, body.q, body.v, body.spin, loss.remaining,
                new Matrix3d().scaling(loss.inertia));
    }
}
