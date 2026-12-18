package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Replay.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Constant mass speed sweep. The approach poses and catalog quotes come from the integrated server. */
final class Severity {
    static List<ReplayMaterials.Cell> survey() throws IOException {
        var rows = new HashMap<String, ReplayMaterials.Resistance>();
        for (var line : Files.readAllLines(Path.of("endeavour-materials.txt"))) {
            var s = line.split(" ");
            if (rows.put(s[0], new ReplayMaterials.Resistance(Long.parseLong(s[2]), Double.parseDouble(s[3]))) != null)
                throw new AssertionError("duplicate quote");
        }
        var cells = new ArrayList<ReplayMaterials.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("slide100.real.frame.gz")))))) {
            for (var line : input.lines().skip(3).toList()) {
                var s = line.split(" ");
                var key = s[4].substring(6, s[4].indexOf('}'));
                cells.add(new ReplayMaterials.Cell(Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), Integer.parseInt(s[3]), s[4], rows.get(key)));
            }
        }
        if (cells.size() != 4872 || rows.size() != 59) throw new AssertionError("partial survey");
        return cells;
    }

    static int sweep(List<ReplayMaterials.Cell> cells, int speed) throws IOException {
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var a = body(poses.get(0));
        var b = body(poses.get(1));
        b.v.z = speed;
        var solver = new ContactSolver(cells);
        double energy = a.energy() + b.energy(), work = 0;
        var linear = momentum(a).add(momentum(b));
        var spin = angular(a).add(angular(b));
        int first = -1, last = -1;
        double peak = 0;
        for (int i = 0; i < 240; i++) {
            long start = System.nanoTime();
            var result = solver.step(a, b, 1. / 60, 32);
            peak = Math.max(peak, (System.nanoTime() - start) * 1e-6);
            if (result == null) throw new AssertionError(speed + " rejected at " + i + " failures " + solver.failureCount);
            if (result.spent() > 0) {
                if (first < 0) first = i;
                last = i;
            }
            work += result.spent();
            check(energy - a.energy() - b.energy(), work, .01);
            check(solver.receipts(), work, .01);
            check(linear.distance(momentum(a).add(momentum(b))), 0, .001);
            check(spin.distance(angular(a).add(angular(b))), 0, .01);
            if (solver.unresolved(a, b) != 0) throw new AssertionError("unresolved at " + i);
            if (b.v.z < a.v.z && solver.failureCount == 0 && speed >= 30)
                throw new AssertionError("reversed before failure");
        }
        long left = Arrays.stream(solver.l).filter(c -> c.q.left == 0).count();
        long right = Arrays.stream(solver.r).filter(c -> c.q.left == 0).count();
        System.out.println(speed+" m/s "+work+" J "+left+" + "+right+" failures "+first+".."+last
                +" closing "+(b.v.z-a.v.z)+" remaining dz "+(a.p.z-b.p.z)+" peak ms "+peak);
        if (first < 0 || left + right != solver.failureCount) throw new AssertionError("missing work");
        if (speed >= 30 && (left == 0 || right == 0 || last == first))
            throw new AssertionError("no progressive failure of both hulls");
        return solver.failureCount;
    }

    public static void main(String[] args) throws IOException {
        var cells = survey();
        int previous = 0;
        for (int speed : new int[]{5, 10, 30, 50, 100, 130, 200, 300}) {
            int losses = sweep(cells, speed);
            // Through-penetration can eject the attackers with residual energy.
            // Only require strict growth below perforation on this geometry.
            if (speed <= 100 && losses <= previous) throw new AssertionError("severity plateau");
            previous = losses;
        }
    }
}
