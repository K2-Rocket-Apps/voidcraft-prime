package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Replay.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** First seven loaded frames of drop17, up to the slowest callback. */
final class Burst {
    public static void main(String[] args) throws Exception {
        var cells = new ArrayList<ReplayMaterials.Cell>();
        // Take only original cell identity, never the later deformation.
        try (var reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("oblique.real.frame.gz")))))) {
            for (String line : reader.lines().skip(3).toList()) {
                var c = line.split(" ");
                cells.add(Replay.recordedCell(Integer.parseInt(c[0]), Integer.parseInt(c[1]),
                        Integer.parseInt(c[2]), Integer.parseInt(c[3]), c[4]));
            }
        }
        var lines = Files.readAllLines(Path.of("burst.txt"));
        if (cells.size() != 4872 || lines.size() != 21) throw new AssertionError("bad flight");
        int repeats = Integer.getInteger("burst", 1);
        // Retain the original measurement comparison even as the force law evolves.
        // Keep the earlier laws as controls. The new edge law changes
        // material carried across steps, even at identical host velocities.
        double[] revised = {47286606.92720592, 122968407.89365613, 248008265.5373764, 566932796.5404913,
                671696433.2445053, 364511973.3301477, 362866018.20948815};
        int[] counts = {11, 47, 114, 277, 482, 670, 730};
        double[] shared = {48482460.912498385, 123415122.72173667, 253100323.05730307, 581937008.2774471,
                686891043.4455407, 372551276.8913414, 372112907.18999577};
        for (int run = -3; run < repeats; run++) {
            boolean original = run == -3;
            boolean edge = run == -1;
            var solver = run < 0 ? new ContactSolver(cells) {
                @Override
                double resolvedFraction(double extraTravel) {
                    // Historical snapshots gave the entire load to any faster feature.
                    return 1;
                }

                @Override
                boolean retainMateWork() {
                    return false;
                }

                @Override
                double reloadStroke(double initial, double end, double ramp) {
                    return original ? end : super.reloadStroke(initial, end, ramp);
                }

                @Override
                double entryStroke(TrialCell x, TrialCell y, double stroke, double entry, double exit) {
                    return edge ? super.entryStroke(x, y, stroke, entry, exit) : stroke;
                }
            } : new ContactSolver(cells);
            long peak = 0, total = 0;
            for (int i = 0; i < lines.size(); i += 3) {
                var a = body(lines.get(i + 1));
                var b = body(lines.get(i + 2));
                var step = Arrays.stream(lines.get(i).split(" ")).mapToDouble(Double::parseDouble).toArray();
                if (step[0] != 24986 + 2 * i || step.length != 42) throw new AssertionError("missing input");
                var d = Arrays.copyOfRange(step, 6, step.length);
                solver.u.drive = forecast(a, d, 0, 10);
                solver.v.drive = forecast(b, d, 1, 10);
                double before = a.energy() + b.energy(), paid = solver.receipts();
                var linear = momentum(a).add(momentum(b));
                var spin = angular(a).add(angular(b));
                if (run == 0 && i == 0) {
                    // Refuse a proposal that would remove eleven actual bow
                    // cells. Retrying below must reproduce the original burst.
                    int[] proposed = {0};
                    var refused = solver.step(a, b, 1. / 60, 32, work -> {
                        check(work, shared[0], .001);
                        for (var c : solver.active)
                            if (c.q.left > 0 && c.left == 0) proposed[0]++;
                        return false;
                    });
                    if (refused != null || proposed[0] != counts[0] || solver.receiptCount() != 0
                            || solver.failureCount != 0 || solver.receipts() != paid || a.energy() + b.energy() != before)
                        throw new AssertionError("refused bow cuts escaped");
                }
                long start = System.nanoTime();
                var result = solver.step(a, b, 1. / 60, 32);
                long elapsed = System.nanoTime() - start;
                peak = Math.max(elapsed, peak);
                total += elapsed;
                double count = run >= 0 ? counts[i / 3] : edge && i == 18 ? 749 : step[3];
                if (result == null || solver.failureCount != count || solver.unresolved(a, b) != 0)
                    throw new AssertionError("contact regression at " + step[0]);
                if (run >= 0) check(result.spent(), shared[i / 3], .001);
                else if (edge) check(result.spent(), revised[i / 3], .001);
                else if (original) check(result.spent(), step[2], .001);
                else check(result.spent(), step[2], .001 + 1e-9 * step[2]);
                check(linear.distance(momentum(a).add(momentum(b))), 0, .001);
                check(spin.distance(angular(a).add(angular(b))), 0, .01);
                check(before - a.energy() - b.energy(), result.spent(), .001);
                check(solver.receipts() - paid, result.spent(), .001);
            }
            if (run >= 0) System.out.println("burst " + run + " total ms " + total / 1e6 + " peak ms " + peak / 1e6);
        }
    }
}
