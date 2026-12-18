package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Manifold.*;
import static dev.voidcraft.adapter.vs.contact.Replay.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.joml.Vector3d;

/** Independent census of both hulls after every loaded interval, before the next impulse. */
final class Erosion {
    static void census(Body body, Node[] cells, Map<String, Double> weights) {
        double mass = 0;
        var moment = new Vector3d();
        for (Node n : cells) {
            if (n.left == 0) continue;
            var c = n.c;
            String k = c.state().substring(6, c.state().indexOf('}'));
            double kg = weights.get(k);
            mass += kg;
            moment.fma(kg, new Vector3d(c.x() + .5, c.y() + .5, c.z() + .5));
        }
        check(body.mass, mass, .001);
        check(body.origin.distance(moment.div(mass)), 0, 2e-6);
    }

    public static void main(String[] args) throws IOException {
        retainedVelocity();
        checkMassAdmission();
        var weights = new HashMap<String,Double>();
        for (var line : Files.readAllLines(Path.of("endeavour-weights.txt"))) {
            var fields = line.split(" ");
            if (weights.put(fields[0], Double.valueOf(fields[1])) != null)
                throw new AssertionError("duplicate mass");
        }
        for (int speed : new int[] {2, 5, 10, 30, 50, 100, 130, 200, 300}) sweep(speed, weights);
    }

    // Freeze just the host mass properties to the intact hull. The two
    // velocities must still agree at every surviving point under a load.
    // active130 at 33155. Native centre moved over a metre with no
    // further loss on this side. Keep the actual host acceleration.
    private static void retainedVelocity() throws IOException {
        Map<String, double[]> frames = new HashMap<>();
        for (var line : Files.readAllLines(Path.of("offset.txt"))) {
            String[] fields = line.split(" ");
            frames.put(fields[0] + fields[1], Arrays.stream(fields).skip(1)
                    .mapToDouble(Double::parseDouble).toArray());
        }
        var input = frames.get("INPUT33155");
        var after = frames.get("INPUT33161");
        var step = frames.get("STEP33155");
        var start = frames.get("ACTIVE33155");
        var before = triple(input, 1).sub(triple(frames.get("HOST33155"), 1));
        var current = triple(after, 1).sub(triple(frames.get("HOST33161"), 1));
        var measured = frames.get("ACTIVE33161");
        var rot = new org.joml.Quaterniond(after[19], after[20], after[21], after[22]);
        var expected = triple(start, 9).fma(1 / .525, triple(input, 7).sub(triple(start, 9)))
                .fma(-1 / start[1], triple(step, 23));
        check(expected.distance(triple(measured, 9)), .4432549502763938, 1e-8);
        var spin = triple(measured, 15);
        var shift = HostResponse.rebase(before, current, rot, spin);
        check(expected.distance(triple(measured, 9).add(shift)), 0, 1e-6);
        check(HostResponse.rebase(current, current, rot, spin).length(), 0, 0);
        check(HostResponse.rebase(current, before, rot, spin).add(shift).length(), 0, 1e-12);
    }

    private static double checkResponse(Body host, Body hull, BodyState start, Vector3d impulse, Vector3d moment) {
        var arm = hull.origin.sub(host.origin, new Vector3d()).rotate(start.orientation());
        var angularChange = hull.inverse.transform(moment, new Vector3d());
        var requested = impulse.div(hull.mass, new Vector3d());
        var response = HostResponse.equivalent(host, hull, start.orientation(), impulse, moment);
        var sent = response.impulse();
        var torque = response.torque();
        var turn = host.inverse.transform(torque, new Vector3d());
        var actual = sent.div(host.mass, new Vector3d()).add(turn.cross(arm, new Vector3d()));
        check(turn.distance(angularChange), 0, 1e-10);
        check(actual.distance(requested), 0, 1e-10);
        check(actual.add(start.velocity()).distance(hull.v), 0, 1e-10);
        check(turn.add(start.spin()).distance(hull.spin), 0, 1e-10);
        var endpoint = response.atEnd(host, hull, start.orientation());
        // Even without a load a rotating offset changes the survivor's
        // velocity relative to the host. Verify the free-flight endpoint too.
        sent = endpoint.impulse();
        var oldV = start.velocity().sub(start.spin().cross(arm, new Vector3d()), new Vector3d());
        var predicted = start.position().sub(arm, new Vector3d())
                .fma(1. / 60, oldV).fma(.525 / (60 * host.mass), sent);
        var end = hull.origin.sub(host.origin, new Vector3d()).rotate(hull.q);
        double gap = predicted.add(end).distance(hull.p);
        double drift = oldV.fma(1 / host.mass, sent).add(turn.cross(end, new Vector3d())).distance(hull.v);
        check(drift, 0, 1e-10);
        return gap;
    }

    static void checkMassAdmission() throws IOException {
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var cells = Severity.survey();
        for (double invalid : new double[] {Double.NaN, 3e6, 2.4e6}) {
            var solver = new ContactSolver(cells);
            var kg = new IdentityHashMap<ContactMaterial.Cell, Double>();
            var a = body(poses.get(0));
            var b = body(poses.get(1));
            for (var c : cells) kg.put(c, c.side() == 0 ? 1000. : invalid);
            var left = new ShedMass(0, kg);
            var right = new ShedMass(1, kg);
            boolean refused = false;
            kg.replaceAll((cell, weight) -> 1000.);
            for (int step = 0; step < 12; step++) {
                var before = new BodyState(a);
                var other = new BodyState(b);
                var first = a;
                var second = b;
                double paid = solver.receipts();
                int count = solver.failureCount;
                boolean[] failing = {false};
                var out = solver.step(a, b, 1. / 60, 32, (work, cuts) ->
                        ShedMass.check(solver, cuts, (cell, prior, remaining) -> {
                            if (cell.side() == 1 && remaining == 0) failing[0] = true;
                            return true;
                        }, first, second, left, right));
                if (!failing[0]) {
                    if (out == null) throw new AssertionError("unexpected refusal before first cut");
                    a = left.update(a, solver);
                    b = right.update(b, solver);
                    continue;
                }
                if (out != null || solver.failureCount != count || solver.receipts() != paid
                        || !before.equals(new BodyState(a)) || !other.equals(new BodyState(b))
                        || left.lost + right.lost != count || hasImpulse(solver))
                    throw new AssertionError("invalid mass admitted before the host could apply the reaction");
                refused = true;
                break;
            }
            if (!refused) throw new AssertionError("did not exercise a real failure");
        }
    }

    private static void sweep(int speed, Map<String, Double> weights) throws IOException {
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var cells = Severity.survey();
        var solver = new ContactSolver(cells);
        var kg = new IdentityHashMap<ContactMaterial.Cell,Double>();
        for (var c : cells) kg.put(c, weights.get(c.state().substring(6, c.state().indexOf('}'))));
        var left = new ShedMass(0, kg);
        var right = new ShedMass(1, kg);
        var a = body(poses.get(0));
        var b = body(poses.get(1));
        b.v.z = speed;
        census(a, solver.grid.left, weights);
        census(b, solver.grid.right, weights);
        var linear = momentum(a).add(momentum(b));
        var spin = angular(a).add(angular(b));
        double energy = a.energy() + b.energy(), work = 0;
        int changes = 0;
        double peak = 0;
        var intactA = body(poses.get(0));
        var intactB = body(poses.get(1));
        try {
            HostResponse.equivalent(intactA, a, a.q, new Vector3d(Double.NaN), new Vector3d());
            throw new AssertionError("accepted a nonfinite impulse");
        } catch (IllegalArgumentException expected) {
            // No host command may be built from a nonfinite contact.
        }
        for (int i = 0; i < 240; i++) {
            int before = solver.failureCount;
            var priorA = new BodyState(a);
            var priorB = new BodyState(b);
            var first = a;
            var second = b;
            var result = solver.step(a, b, 1. / 60, 32, (paid, cuts) ->
                    ShedMass.check(solver, cuts, (cell, prior, remaining) -> true, first, second, left, right));
            if (result == null) throw new AssertionError("rejected at " + i);
            work += result.spent();
            peak = Math.max(peak, checkResponse(intactA, a, priorA,
                    new Vector3d(solver.j).negate(), new Vector3d(solver.torqueA).negate()));
            peak = Math.max(peak, checkResponse(intactB, b, priorB, solver.j, solver.torqueB));
            a = left.update(a, solver);
            b = right.update(b, solver);
            check(solver.failureCount, left.lost + right.lost, 0);
            check(energy - a.energy() - b.energy(), work + left.energy + right.energy, .01);
            check(solver.receipts(), work, .01);
            check(linear.distance(momentum(a).add(momentum(b)).add(left.momentum).add(right.momentum)), 0, .001);
            check(spin.distance(angular(a).add(angular(b)).add(left.angular).add(right.angular)), 0, .01);
            if (solver.failureCount == before) continue;
            if (a != left.update(a, solver) || b != right.update(b, solver))
                throw new AssertionError("charged the same material twice");
            changes++;
            census(a, solver.grid.left, weights);
            census(b, solver.grid.right, weights);
        }
        // An independent geometry consumer may receive the whole list after a long delay.
        // Its reconstructed membership must match the every-step consumer exactly.
        Body[] finalHulls = {a, b};
        for (int side = 0; side < 2; side++) {
            var delayed = new ShedMass(side, kg);
            var bulk = delayed.update(body(poses.get(side)), solver);
            check(bulk.mass, finalHulls[side].mass, 0);
            check(bulk.origin.distance(finalHulls[side].origin), 0, 2e-6);
            check(bulk.I.m00(), finalHulls[side].I.m00(), 2);
        }
        if (!(peak < ContactSolver.TrialCell.Y / 100))
            throw new AssertionError("host drift exceeds one percent of the yield ramp " + peak);
        System.out.println(speed + " m/s mapped centre peak error " + peak);
        System.out.println(speed + " m/s instant mass " + a.mass + " " + b.mass + " work " + work + " exported "
                + (left.energy + right.energy) + " failures " + left.lost + " " + right.lost);
        if (speed == 2) {
            if (work <= 0 || solver.failureCount != 0) throw new AssertionError("gentle approach broke a block");
        } else if (changes < 2) throw new AssertionError("missing progressive mass change");
    }
}
