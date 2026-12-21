package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.Manifold.Body;
import dev.voidcraft.adapter.vs.contact.Manifold.Node;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import org.joml.Intersectiond;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Static gravity balance on a protected, level floor in world coordinates. */
final class Support {
    private Support() {}

    private record Foot(Node node, Vector3d column, double capacity, double traction, double slope, double range) {}

    // Sum normal forces and their moments about the ship centre. A negative
    // normal reaction would pull on the floor. Drop that contact and retry.
    static boolean holds(ContactSolver solver, Body ship, int floor, double gravity) {
        if (!(Double.isFinite(gravity) && gravity > 0 && Double.isFinite(ship.mass) && ship.mass > 0)
                || ship.v.lengthSquared() != 0 || ship.spin.lengthSquared() != 0) return false;
        return carries(solver, ship, floor, new Vector3d(0, gravity * ship.mass, 0), new Vector3d());
    }

    static boolean carries(ContactSolver solver, Body ship, int floor, Vector3d load, Vector3d torque) {
        int tier = bearingTier(solver, ship, 0);
        return balance(solver, ship, floor, tier, load, torque, 0, null);
    }

    record Arrest(Vector3d impulse, Vector3d moment, double heat, double externalWork, double integrationLoss,
            Map<Node, Double> springs) {
        double stored() {
            return springs.values().stream().mapToDouble(Double::doubleValue).sum();
        }
    }

    // Candidate applying a uniform reaction over the next host interval.
    // Caller retains ownership and must compare the next actual velocity.
    static Arrest arrest(ContactSolver solver, Body ship, int floor, Vector3d force, Vector3d torque, double dt) {
        return arrest(solver, ship, floor, force, torque, dt, null);
    }

    // Only carry this state across adjacent accepted support intervals.
    // A dynamic step ends support and dissipates any remaining stored work.
    static Arrest arrest(ContactSolver solver, Body ship, int floor, Vector3d force, Vector3d torque,
            double dt, Arrest prior) {
        if (!(dt > 0 && dt <= .1 && ship.mass > 0 && Double.isFinite(ship.mass))) return null;
        var impulse = ship.v.mul(-ship.mass, new Vector3d()).fma(-dt, force);
        var moment = ship.I.transform(ship.spin, new Vector3d()).negate().fma(-dt, torque);
        // For 20 equal host substeps ending at zero, the mean post-substep
        // velocity is .475 of the initial value. Report the remaining 5%
        // kinetic energy separately from work at the contact.
        double work = -.475 * (impulse.dot(ship.v) + moment.dot(ship.spin));
        double external = .475 * dt * (force.dot(ship.v) + torque.dot(ship.spin));
        int tier = bearingTier(solver, ship, .475 * dt);
        if (!Double.isFinite(work) || !balance(solver, ship, floor, tier,
                new Vector3d(impulse).div(dt), new Vector3d(moment).div(dt), .475 * dt, null)) return null;
        // The braking moment can be feasible even when the motion during
        // that same interval unloads every foot on one side. The endpoint
        // must sustain the external wrench without the braking component.
        var end = new Body(new Vector3d(ship.p).fma(.475 * dt, ship.v), ship.origin,
                new Quaterniond(ship.q).integrate(.475 * dt, ship.spin.x, ship.spin.y, ship.spin.z).normalize(),
                new Vector3d(), new Vector3d(), ship.mass, new Matrix3d());
        var limits = new IdentityHashMap<Node, Double>();
        if (!balance(solver, end, floor, tier, new Vector3d(force).negate(), new Vector3d(torque).negate(), 0, limits))
            return null;
        // A separating residual does positive work against gravity. Only
        // previously loaded, still bearing material can pay for that work.
        // Never treat a small speed as permission to discard energy.
        var charges = new IdentityHashMap<Node, Double>();
        double retained = 0, capacity = 0;
        for (var foot : limits.entrySet()) {
            var node = foot.getKey();
            double previous = prior == null ? 0 : prior.springs.getOrDefault(node, 0.);
            double carried = Math.min(foot.getValue(), previous);
            retained += carried;
            // Only normal approach can load the spring. Sliding work
            // dissipates. No transfer of stored work between material cells.
            var c = node.c;
            var arm = new Vector3d(c.x() + .5, c.y() + .5, c.z() + .5)
                    .sub(ship.origin).add(node.shift);
            var up = ship.q.transformInverse(new Vector3d(0, 1, 0));
            for (int k = 0; k < 3; k++)
                arm.setComponent(k, arm.get(k) - .5 * Math.signum(up.get(k)) * node.size.get(k));
            arm.rotate(ship.q);
            double travel = -.475 * dt * (ship.v.y + ship.spin.z * arm.x - ship.spin.x * arm.z);
            double charge = 0;
            if (travel > 0 && ship.p.y + arm.y <= floor + tier + 1e-7) {
                var trial = new ContactSolver.TrialCell(node);
                trial.left = node.left;
                trial.size.set(node.size);
                double slope = trial.slope(up.maxComponent(), Math.abs(up.get(up.maxComponent())));
                charge = Math.min(foot.getValue() - carried, .5 * slope * travel * travel);
            }
            capacity += charge;
            charges.put(node, charge);
            foot.setValue(carried);
        }
        if (!(retained + work >= 0 && Double.isFinite(capacity))) return null;
        double keep = work < 0 ? (retained + work) / retained : 1;
        double uptake = capacity == 0 ? 0 : Math.max(0, Math.min(1, work / capacity));
        limits.replaceAll((node, value) -> value * keep + charges.get(node) * uptake);
        double heat = Math.max(0, (prior == null ? 0 : prior.stored()) - retained)
                + Math.max(0, work - capacity);
        return new Arrest(impulse, moment, heat, external, .05 * ship.energy(), Map.copyOf(limits));
    }

    // Estimate the highest possible contact under the swept hull. A raised
    // pad elsewhere in the terrain survey must not obscure a lower floor.
    // Include the full surviving shape and bound all corner travel during
    // braking. If a cell could touch a step edge the higher tier wins and
    // the single-plane check below still has to prove every low corner.
    private static int bearingTier(ContactSolver solver, Body ship, double travelTime) {
        var grid = solver.grid;
        if (grid.ny <= 1 || solver.excavate) return 0;
        var x = ship.q.transformInverse(new Vector3d(1, 0, 0)).absolute();
        var y = ship.q.transformInverse(new Vector3d(0, 1, 0)).absolute();
        var z = ship.q.transformInverse(new Vector3d(0, 0, 1)).absolute();
        var worldX = new Vector3d(1, 0, 0);
        var worldY = new Vector3d(0, 1, 0);
        var worldZ = new Vector3d(0, 0, 1);
        var axisX = ship.q.transform(worldX, new Vector3d());
        var axisY = ship.q.transform(worldY, new Vector3d());
        var axisZ = ship.q.transform(worldZ, new Vector3d());
        var half = new Vector3d();
        var tile = new Vector3d();
        var extent = new Vector3d();
        var offset = new Vector3d();
        var center = new Vector3d();
        double turn = ship.spin.length() * travelTime;
        double drift = ship.v.length() * travelTime;
        int top = grid.ny - 1;
        int tier = 0;
        for (var cell : solver.l) {
            var node = cell.q;
            if (node.left == 0) continue;
            var c = node.c;
            offset.set(c.x() + .5, c.y() + .5, c.z() + .5).sub(ship.origin).add(node.shift);
            double pad = 1e-7 + drift + turn * (offset.length() + .5 * node.size.length());
            // Keep the swept neighborhood bounded. Larger motion still
            // requires the original highest-tier proof or a dynamic solve.
            if (!(pad <= .5)) return top;
            ship.q.transform(offset, center).add(ship.p).sub(grid.lx, grid.ly, grid.lz);
            double lo = center.y - .5 * y.dot(node.size) - pad;
            if (lo > grid.ny) continue;
            double dx = .5 * x.dot(node.size) + pad, dz = .5 * z.dot(node.size) + pad;
            double hi = center.y + .5 * y.dot(node.size) + pad;
            if (!(center.x - dx >= 0 && center.x + dx < grid.nx
                    && center.z - dz >= 0 && center.z + dz < grid.nz && lo >= -1)) return top;
            for (int j = Math.min(top, (int) hi); j > tier && j + 1 >= lo; j--) {
                for (int i = (int) (center.x - dx); i <= center.x + dx; i++) {
                    for (int k = (int) (center.z - dz); k <= center.z + dz; k++) {
                        // A rotated plate's enclosing box can straddle
                        // a ledge without touching it. Expand the terrain
                        // cube by the same upper bound on corner motion
                        // before testing all 15 separating axes.
                        if (solver.at(i, j, k) != null
                                && Intersectiond.testObOb(center, axisX, axisY, axisZ, half.set(node.size).mul(.5),
                                        tile.set(i + .5, j + .5, k + .5), worldX, worldY, worldZ,
                                        extent.set(.5 + pad))) {
                            tier = j;
                            if (tier == top) return top;
                        }
                    }
                }
            }
        }
        return tier;
    }

    private static boolean balance(ContactSolver solver, Body ship, int floor, int tier, Vector3d load,
            Vector3d torque, double travelTime, Map<Node, Double> limits) {
        if (!load.isFinite() || !torque.isFinite() || load.y <= 0) return false;
        var grid = solver.grid;
        if (grid.ny < 1 || grid.ly != floor - 1 || solver.excavate) return false;
        // A protected platform may have more material below it. A
        // single-plane arrest is valid only on the highest reachable tier.
        // Overhangs, lower contacts and step edges still need a dynamic
        // solve if any low corner lacks support at that elevation.
        floor = Math.addExact(floor, tier);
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
            var rock = solver.at(x, tier, z);
            if (rock == null || !rock.q.c.fullCube() || rock.q.left != rock.q.price) return false;
            // The force at the end of the material's reload ramp, projected
            // onto its most closely aligned local axis.
            int face = up.maxComponent();
            double projection = Math.abs(up.get(face));
            double width = n.size.get(face);
            var trial = new ContactSolver.TrialCell(n);
            trial.left = n.left;
            trial.size.set(n.size);
            double ramp = trial.ramp(face, width);
            double reload = ramp * projection;
            if (!(gap >= -reload)) return false;
            if (travelTime > 0) {
                var velocity = ship.spin.cross(corner, new Vector3d()).add(ship.v);
                if (!(velocity.length() * travelTime <= reload + Math.min(0, gap))) return false;
            }
            double limit = trial.slope(face, projection)
                    * (trial.yieldAt(face, width, ramp) + ramp) * projection;
            feet.add(new Foot(n, new Vector3d(1, -corner.z, corner.x), limit,
                    Math.min(ContactSolver.shear(cell), ContactSolver.shear(rock)),
                    trial.slope(face, projection), reload));
        }
        double height = floor - ship.p.y;
        // Horizontal reaction acts at floor height. Remove its contribution to
        // roll and pitch before distributing normal pressure over the footprint.
        var required = new Vector3d(load.y, torque.x - height * load.z, torque.z + height * load.x);
        if (distribute(new ArrayList<>(feet), required, load, torque, limits, height, false)) return true;
        if (limits != null) limits.clear();
        return distribute(feet, required, load, torque, limits, height, true);
    }

    private static boolean distribute(ArrayList<Foot> feet, Vector3d required, Vector3d load,
            Vector3d torque, Map<Node, Double> limits, double height, boolean weighted) {
        var total = new Vector3d();
        // On retry minimize the sum of squared normal reactions weighted by inverse
        // bearing capacity. Equal reactions can overload a small remaining
        // sliver while a stronger neighbouring face still has room to carry
        // the load. Keep the exact wrench and per-contact limits below.
        while (feet.size() >= 3) {
            var matrix = new Matrix3d().zero();
            for (Foot foot : feet) {
                var v = foot.column;
                for (int i = 0; i < 3; i++)
                    for (int j = 0; j < 3; j++) matrix.set(i, j, matrix.get(i, j)
                            + (weighted ? foot.capacity : 1) * v.get(i) * v.get(j));
            }
            if (!(matrix.determinant() > 0)) return false;
            var solution = matrix.invert().transform(new Vector3d(required));
            double minimum = 0;
            Foot remove = null;
            total.zero();
            for (Foot foot : feet) {
                double force = (weighted ? foot.capacity : 1) * foot.column.dot(solution);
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
                polar += (weighted ? foot.capacity : 1) * foot.column.dot(solution) * (x * x + z * z);
            }
            if (!(polar > 0)) return false;
            double yaw = (torque.y - cz * load.x + cx * load.z) / polar;
            var force = new Vector3d();
            var moment = new Vector3d();
            for (Foot foot : feet) {
                double n = (weighted ? foot.capacity : 1) * foot.column.dot(solution);
                double x = foot.column.z, z = -foot.column.y;
                double fx = n * (load.x / load.y + yaw * (z - cz));
                double fz = n * (load.z / load.y - yaw * (x - cx));
                if (!(n <= foot.capacity && Math.hypot(fx, fz) <= n * foot.traction)) return false;
                // Elastic potential F²/(2k), bounded by the remaining reload ramp.
                if (limits != null) limits.put(foot.node, .5 * n * Math.min(n / foot.slope, foot.range));
                force.add(fx, n, fz);
                moment.add(height * fz - z * n, z * fx - x * fz, x * n - height * fx);
            }
            return force.distance(load) < 1e-6 && moment.distance(torque) < 1e-6;
        }
        return false;
    }
}
