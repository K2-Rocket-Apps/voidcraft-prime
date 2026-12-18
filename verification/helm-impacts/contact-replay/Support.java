package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Manifold.*;

import java.util.ArrayList;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Static gravity balance on a protected, level floor in world coordinates. */
final class Support {
    private Support() {}

    private record Foot(Vector3d column, double capacity, double traction) {}

    // Sum normal forces and their moments about the ship centre. A negative
    // normal reaction would pull on the floor. Drop that contact and retry.
    static boolean holds(ContactSolver solver, Body ship, int floor, double gravity) {
        if (!(Double.isFinite(gravity) && gravity > 0 && Double.isFinite(ship.mass) && ship.mass > 0)
                || ship.v.lengthSquared() != 0 || ship.spin.lengthSquared() != 0) return false;
        return carries(solver, ship, floor, new Vector3d(0, gravity * ship.mass, 0), new Vector3d());
    }

    static boolean carries(ContactSolver solver, Body ship, int floor, Vector3d load, Vector3d torque) {
        return balance(solver, ship, floor, load, torque, 0);
    }

    record Arrest(Vector3d impulse, Vector3d moment, double heat, double externalWork, double integrationLoss) {}

    // Candidate applying a uniform reaction over the next host interval.
    // Caller retains ownership and must compare the next actual velocity.
    static Arrest arrest(ContactSolver solver, Body ship, int floor, Vector3d force, Vector3d torque, double dt) {
        if (!(dt > 0 && dt <= .1 && ship.mass > 0 && Double.isFinite(ship.mass))) return null;
        var impulse = ship.v.mul(-ship.mass, new Vector3d()).fma(-dt, force);
        var moment = ship.I.transform(ship.spin, new Vector3d()).negate().fma(-dt, torque);
        // For 20 equal host substeps ending at zero, the mean post-substep
        // velocity is .475 of the initial value. Report the remaining 5%
        // kinetic energy separately from work at the contact.
        double heat = -.475 * (impulse.dot(ship.v) + moment.dot(ship.spin));
        double external = .475 * dt * (force.dot(ship.v) + torque.dot(ship.spin));
        if (!(heat >= 0) || !balance(solver, ship, floor,
                new Vector3d(impulse).div(dt), new Vector3d(moment).div(dt), .475 * dt)) return null;
        // The braking moment can be feasible even when the motion during
        // that same interval unloads every foot on one side. The endpoint
        // must sustain the external wrench without the braking component.
        var end = new Body(new Vector3d(ship.p).fma(.475 * dt, ship.v), ship.origin,
                new Quaterniond(ship.q).integrate(.475 * dt, ship.spin.x, ship.spin.y, ship.spin.z).normalize(),
                new Vector3d(), new Vector3d(), ship.mass, new Matrix3d());
        if (!carries(solver, end, floor, new Vector3d(force).negate(), new Vector3d(torque).negate()))
            return null;
        return new Arrest(impulse, moment, heat, external, .05 * ship.energy());
    }

    private static boolean balance(ContactSolver solver, Body ship, int floor, Vector3d load,
            Vector3d torque, double travelTime) {
        if (!load.isFinite() || !torque.isFinite() || load.y <= 0) return false;
        var grid = solver.grid;
        if (grid.ny != 1 || grid.ly != floor - 1 || solver.excavate) return false;
        var up = ship.q.transformInverse(new Vector3d(0, 1, 0));
        var corner = new Vector3d();
        var feet = new ArrayList<Foot>();
        for (var cell : solver.l) {
            var n = cell.q;
            if (n.left == 0) continue;
            var c = n.c;
            corner.set(c.x() + .5, c.y() + .5, c.z() + .5).sub(ship.origin).add(n.shift);
            for (int k = 0; k < 3; k++)
                corner.setComponent(k, corner.get(k) - .5 * Math.signum(up.get(k)) * n.size.get(k));
            corner.rotate(ship.q);
            double gap = corner.y + ship.p.y - floor;
            if (gap > 1e-7) continue;
            if (!corner.isFinite()) return false;
            int x = (int) Math.floor(ship.p.x + corner.x) - grid.lx;
            int z = (int) Math.floor(ship.p.z + corner.z) - grid.lz;
            if (x < 0 || z < 0 || x >= grid.nx || z >= grid.nz) return false;
            var rock = solver.at(x, 0, z);
            if (rock == null || rock.q.left != rock.q.price) return false;
            // The force at the end of the material's reload ramp, projected
            // onto its most closely aligned local axis.
            int face = up.maxComponent();
            double projection = Math.abs(up.get(face));
            double width = n.size.get(face);
            var trial = new ContactSolver.TrialCell(n);
            trial.left = n.left;
            trial.size.set(n.size);
            double reload = trial.ramp(width) * projection;
            if (!(gap >= -reload)) return false;
            if (travelTime > 0) {
                var velocity = ship.spin.cross(corner, new Vector3d()).add(ship.v);
                if (!(velocity.length() * travelTime <= reload + Math.min(0, gap))) return false;
            }
            double limit = trial.slope(face, projection)
                    * (trial.yieldAt(width) + trial.ramp(width)) * projection;
            feet.add(new Foot(new Vector3d(1, -corner.z, corner.x), limit,
                    Math.min(ContactSolver.shear(cell), ContactSolver.shear(rock))));
        }
        double height = floor - ship.p.y;
        // Horizontal reaction acts at floor height. Remove its contribution to
        // roll and pitch before distributing normal pressure over the footprint.
        var required = new Vector3d(load.y, torque.x - height * load.z, torque.z + height * load.x);
        var total = new Vector3d();
        while (feet.size() >= 3) {
            var matrix = new Matrix3d().zero();
            for (Foot foot : feet) {
                var v = foot.column;
                for (int i = 0; i < 3; i++)
                    for (int j = 0; j < 3; j++) matrix.set(i, j, matrix.get(i, j) + v.get(i) * v.get(j));
            }
            if (!(matrix.determinant() > 0)) return false;
            var solution = matrix.invert().transform(new Vector3d(required));
            double minimum = 0;
            Foot remove = null;
            total.zero();
            for (Foot foot : feet) {
                double force = foot.column.dot(solution);
                if (force < minimum) {
                    minimum = force;
                    remove = foot;
                }
                total.fma(force, foot.column);
            }
            if (remove != null) {
                feet.remove(remove);
                continue;
            }
            if (!(total.distance(required) < 1e-6)) return false;
            // Distribute translation in proportion to pressure. Opposed shear
            // about the pressure centre supplies the remaining yaw without
            // changing net force. Check each contact's traction separately.
            double cx = required.z / load.y, cz = -required.y / load.y;
            double polar = 0;
            for (Foot foot : feet) {
                double x = foot.column.z - cx, z = -foot.column.y - cz;
                polar += foot.column.dot(solution) * (x * x + z * z);
            }
            if (!(polar > 0)) return false;
            double yaw = (torque.y - cz * load.x + cx * load.z) / polar;
            var force = new Vector3d();
            var moment = new Vector3d();
            for (Foot foot : feet) {
                double n = foot.column.dot(solution);
                double x = foot.column.z, z = -foot.column.y;
                double fx = n * (load.x / load.y + yaw * (z - cz));
                double fz = n * (load.z / load.y - yaw * (x - cx));
                if (!(n <= foot.capacity && Math.hypot(fx, fz) <= n * foot.traction)) return false;
                force.add(fx, n, fz);
                moment.add(height * fz - z * n, z * fx - x * fz, x * n - height * fx);
            }
            return force.distance(load) < 1e-6 && moment.distance(torque) < 1e-6;
        }
        return false;
    }
}
