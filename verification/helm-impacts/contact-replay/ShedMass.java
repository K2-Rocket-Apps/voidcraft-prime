package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Manifold.*;

import java.util.Map;
import org.joml.Matrix3d;
import org.joml.Vector3d;

/**
 * Isolated scalar-inertia control. Track the linear and rotational kinetic energy
 * exported by failed material separately from the solver's material work.
 * The host retains linear velocity and spin at a mass update. The flux below
 * represents that convention, not individual debris trajectories.
 */
final class ShedMass {
    private final int side;
    private final Map<ReplayMaterials.Cell, Double> mass;
    final Vector3d momentum = new Vector3d(), angular = new Vector3d();
    double energy;
    int lost;
    private int observed;
    private ContactSolver owner;

    ShedMass(int side, Map<ReplayMaterials.Cell, Double> mass) {
        this.side = side;
        this.mass = mass;
    }

    Body update(Body body, ContactSolver solver) {
        if (owner == null) owner = solver;
        if (owner != solver) throw new IllegalArgumentException("wrong contact history");
        int end = solver.receiptCount();
        if (observed == end) return body;
        var first = new Vector3d();
        var r = new Vector3d();
        double kg = 0, moment = 0;
        int count = 0;
        for (int i = observed; i < end; i++) {
            var cell = solver.failure(i);
            if (cell.side() != side) continue;
            double dm = mass.get(cell);
            if (!(dm > 0 && Double.isFinite(dm))) throw new IllegalArgumentException("bad voxel mass");
            r.set(cell.x() + .5, cell.y() + .5, cell.z() + .5).sub(body.origin);
            first.fma(dm, r);
            kg += dm;
            // One third of the trace of a unit cube's inertia about the old origin.
            moment += dm * (1. / 6 + 2. / 3 * r.lengthSquared());
            count++;
        }
        if (count == 0) {
            observed = end;
            return body;
        }
        double remaining = body.mass - kg;
        if (!(remaining > 0)) throw new IllegalStateException("no surviving hull");
        var shift = first.div(-remaining, new Vector3d());
        moment += 2. / 3 * remaining * shift.lengthSquared();
        double inertia = body.I.m00() - moment;
        if (!(inertia > 0)) throw new IllegalStateException("invalid surviving inertia");
        var nextOrigin = body.origin.add(shift, new Vector3d());
        var position = body.p.add(shift.rotate(body.q), new Vector3d());
        // First moment of the outgoing material about the world's origin.
        var exported = first.rotate(body.q).fma(kg, body.p);
        momentum.fma(kg, body.v);
        angular.add(exported.cross(body.v)).fma(moment, body.spin);
        energy += .5 * (kg * body.v.lengthSquared() + moment * body.spin.lengthSquared());
        lost += count;
        observed = end;
        return new Body(position, nextOrigin, body.q, body.v, body.spin, remaining,
                new Matrix3d().scaling(inertia));
    }
}
