package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Manifold.*;
import static dev.voidcraft.verification.contact.Replay.*;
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
        var weights = new HashMap<String,Double>();
        for (var line : Files.readAllLines(Path.of("endeavour-weights.txt"))) {
            var fields = line.split(" ");
            if (weights.put(fields[0], Double.valueOf(fields[1])) != null)
                throw new AssertionError("duplicate mass");
        }
        for (int speed : new int[] {2, 5, 10, 30, 50, 100, 130, 200, 300}) sweep(speed, weights);
    }

    private static void sweep(int speed, Map<String, Double> weights) throws IOException {
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var cells = Severity.survey();
        var solver = new ContactSolver(cells);
        var kg = new IdentityHashMap<ReplayMaterials.Cell,Double>();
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
        for (int i = 0; i < 240; i++) {
            int before = solver.failureCount;
            var result = solver.step(a, b, 1. / 60, 32);
            if (result == null) throw new AssertionError("rejected at " + i);
            work += result.spent();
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
        System.out.println(speed + " m/s instant mass " + a.mass + " " + b.mass + " work " + work + " exported "
                + (left.energy + right.energy) + " failures " + left.lost + " " + right.lost);
        if (speed == 2) {
            if (work <= 0 || solver.failureCount != 0) throw new AssertionError("gentle approach broke a block");
        } else if (changes < 2) throw new AssertionError("missing progressive mass change");
    }
}
