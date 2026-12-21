package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.WrenchTest.vec;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Two Endeavours, first work at 299.83 m/s. The seventh live step was refused. */
final class FastPass {
    private static final double DT = 1. / 60;

    static double[] row(List<String> lines, String tag) {
        var line = lines.stream().filter(s -> s.startsWith("VCERODE " + tag + " ")).findFirst().orElseThrow();
        return Arrays.stream(line.split(" ")).skip(3).mapToDouble(Double::parseDouble).toArray();
    }

    private static Manifold.Body replay(List<String> data, int key, int side, ContactSolver.Pose trial,
            double[] step) {
        var active = row(data, "ACTIVE");
        var host = row(data, "HOST");
        var in = row(data, "INPUT");
        int i = 3 * side, j = 18 + 4 * side;
        var body = new Manifold.Body(vec(active, 2 + i), vec(in, i),
                new Quaterniond(in[j], in[j+1], in[j+2], in[j+3]), vec(active, 8 + i), vec(active, 14 + i),
                active[side], new Matrix3d().scaling(in[26 + side]));
        var batch = data.stream().filter(s -> s.startsWith("VCLOAD ADD "))
                .map(s -> s.split(" ")[2]).findFirst();
        if (batch.isEmpty() != data.contains("VCLOAD EMPTY " + key)
                || batch.isEmpty() && Arrays.stream(row(data, "EXTERNAL")).skip(2).anyMatch(x -> x != 0)) {
            throw new AssertionError("missing recorded force at " + key);
        }
        var loads = WrenchTest.recorded(data, "VCLOAD ADD " + batch.orElse("") + " " + key + " " + (side + 1) + " ");
        trial.drive = loads.predict(body.spin, body.q, DT, host[6 + side]);
        var arm = new Vector3d(body.origin).sub(vec(host, i));
        // The rejected interval has no host STEP row. Reconstruct its world lever
        // directly from the measured origins and the host rotation.
        var lever = step == null ? new Vector3d(arm).rotate(body.q)
                : body.p.sub(vec(step, 10 + i), new Vector3d());
        body.spin.fma(.525, trial.drive.angularChange());
        body.v.fma(.525 * DT / row(data, "EXTERNAL")[side], loads.force())
                .add(body.spin.sub(vec(active, 14 + i), new Vector3d()).cross(lever));
        trial.track(new ShedMass.Frame(body, arm, vec(row(data, "REBASE"), i)));
        return body;
    }

    public static void main(String[] args) throws Exception {
        // Helm-driven Endeavour 5 into 3. A rebased contact stalled as slip vanished.
        sustainedPair("vs3w.txt.gz", 18263, 19097, 2114, 812.243391);
        for (int axis = 0; axis < 3; axis++) {
            for (double shift : new double[]{-1e-4, 1e-4})
                sustainedPair("vs3w.txt.gz", 18263, 19097, 2114, 812.243391, axis, shift);
        }
        // Full Endeavour 5 against Endeavour 5. The loaded pair stalled
        // after the initial 585 removals, before native release.
        sustainedPair("vs5n.txt.gz", 18125, 18641, 585, 47781.67977906);
        for (int axis = 0; axis < 3; axis++) {
            for (double shift : new double[]{-1e-4, 1e-4})
                sustainedPair("vs5n.txt.gz", 18125, 18641, 585, 47781.67977906, axis, shift);
        }
        // At 18581 neither grazing plate fails, but contact must absorb work.
        sustainedPair("vs5e.txt.gz", 18473, 18581, 492, 518694386.727039);
        sustainedPair("orbit193.txt.gz", 31145, 32333, 1778, 63.375763488);
        sustainedPair("orbit179.txt.gz", 23855, 26741, 177, 505.111);
        sustainedPair("orbit176.txt.gz", 24977, 30437, 173, 2636.633);
        flight("orbit152.txt.gz", 48617, 48653, true);
        flight("orbit161.txt.gz", 31217, 32219, false);
    }

    // Orbit 161 held both hulls in contact under continued helm input. Bound the
    // search work across two seconds of sustained load, without weakening the
    // measured position, work, receipt or individual interval checks.
    private static void flight(String trace, int start, int end, boolean refused) throws Exception {
        int passes = 0;
        var checks = new int[2];
        try (var source = new GZIPInputStream(Files.newInputStream(Path.of(trace)));
                var file = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8))) {
            var cells = new ArrayList<ContactMaterial.Cell>();
            for (int n = 0; n < 4872; n++) {
                var s = file.readLine().split(" ");
                cells.add(new ContactMaterial.Cell(Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), Integer.parseInt(s[3]), s[4],
                        new ContactMaterial.Resistance(Long.parseLong(s[5]), Double.parseDouble(s[6]))));
            }
            var solver = new ContactSolver(cells) {
                @Override
                boolean stillSeparate(TrialCell x, TrialCell y, int hint) {
                    boolean skip = super.stillSeparate(x, y, hint);
                    if (skip) {
                        checks[0]++;
                        if (hint >= FIXED_START) checks[1]++;
                        if (super.sweep(x, y) <= 1) throw new AssertionError("missed moving contact");
                    }
                    return skip;
                }
            };
            for (int key = start; key <= end; key += 6) {
                if (Integer.parseInt(file.readLine()) != key) throw new AssertionError("missing live interval");
                var data = new ArrayList<String>();
                for (String line; !(line = file.readLine()).equals(".");) data.add(line);
                var step = refused && key == end ? null : row(data, "STEP");
                var a = replay(data, key, 0, solver.u, step);
                var b = replay(data, key, 1, solver.v, step);
                double energy = a.energy() + b.energy();
                var out = solver.step(a, b, DT, 32);
                if (out == null) throw new AssertionError("refused high speed interval " + key);
                if (!refused && key >= end - 119 * 6) passes += out.passes();
                Replay.check(energy - a.energy() - b.energy(), out.spent(), .01);
                Replay.check(out.materialWork(), out.spent(), .01);
                if (step != null) {
                    Replay.check(out.spent(), step[1], .01);
                    if (solver.failureCount != step[2] || a.p.distance(vec(step, 16)) > 1e-7
                            || b.p.distance(vec(step, 19)) > 1e-7) throw new AssertionError("drift at " + key);
                } else if (out.firstReceipt() != 261 || out.receiptEnd() <= out.firstReceipt()
                        || !(out.spent() > 0) || solver.localOverlaps(a, b) != 0) {
                    throw new AssertionError("incomplete continuation " + out);
                } else System.out.println("300 m/s continued " + out);
            }
            if (file.readLine() != null) throw new AssertionError("unconsumed samples");
        }
        if (!refused) {
            System.out.println("two seconds sustained passes " + passes);
            if (passes != 1438) throw new AssertionError("changed measured solve path " + passes);
            System.out.println("fixed start checks saved " + checks[1] + " of " + checks[0]);
            if (checks[0] == 0 || 2 * checks[1] < checks[0])
                throw new AssertionError("repeated fixed endpoint checks");
        }
    }

    // Replay every accepted interval in these sustained flights before attempting the
    // refused one. Receipts, contact work and positions are distinct checks.
    private static void sustainedPair(String trace, int first, int last, int total, double expected)
            throws Exception {
        sustainedPair(trace, first, last, total, expected, 0, 0);
    }

    @FunctionalInterface
    interface Endpoint {
        void check(ContactSolver solver, Manifold.Body a, Manifold.Body b, List<String> data);
    }

    private static void sustainedPair(String trace, int first, int last, int total, double expected,
            int axis, double shift) throws Exception {
        sustainedPair(trace, first, last, total, expected, axis, shift, null);
    }

    static void sustainedPair(String trace, int first, int last, int total, double expected,
            int axis, double shift, Endpoint verify) throws Exception {
        try (var source = new GZIPInputStream(Files.newInputStream(Path.of(trace)));
                var file = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8))) {
            var cells = new ArrayList<ContactMaterial.Cell>();
            for (int n = 0; n < 4872; n++) {
                var s = file.readLine().split(" ");
                var box = Arrays.stream(s).skip(7).mapToDouble(Double::parseDouble).toArray();
                cells.add(new ContactMaterial.Cell(Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), Integer.parseInt(s[3]), s[4],
                        new ContactMaterial.Resistance(Long.parseLong(s[5]), Double.parseDouble(s[6])), false,
                        new dev.voidcraft.model.block.BlockCollisionBox(box[0], box[1], box[2],
                                box[3], box[4], box[5])));
            }
            var solver = new ContactSolver(cells);
            for (int key = first; key <= last; key += 6) {
                var header = file.readLine().split(" ");
                while (header[0].equals("APERTURE")) {
                    if (header.length != 6 || !solver.projectDoor(Integer.parseInt(header[1]),
                            Integer.parseInt(header[2]), Integer.parseInt(header[3]), Integer.parseInt(header[4]),
                            header[5])) throw new AssertionError("unrecognized door at " + key);
                    header = file.readLine().split(" ");
                }
                if (Integer.parseInt(header[0]) != key) throw new AssertionError("missing step " + key);
                var data = new ArrayList<String>();
                for (String line; !(line = file.readLine()).equals(".");) data.add(line);
                var centers = row(data, "CENTERS");
                var step = new double[16];
                System.arraycopy(centers, 0, step, 10, 6);
                var a = replay(data, key, 0, solver.u, step);
                var b = replay(data, key, 1, solver.v, step);
                // Perturb only the final host velocity. Keep every preceding pose,
                // load and material receipt identical to the recorded flight.
                if (key == last && shift != 0) b.v.setComponent(axis, b.v.get(axis) + shift);
                // Recreate the recorded prefix. Only actual path retries in the prefix
                // carry MOTION. The final interval always requests a measured solve.
                if (verify != null && (key == last || data.stream().anyMatch(r -> r.startsWith("VCERODE MOTION ")))) {
                    var velocity = CompressionTurn.initial(data, 1);
                    velocity.setComponent(axis, velocity.get(axis) + shift);
                    solver.u.track(new ShedMass.Frame(a, solver.u.modelArm, solver.u.jump), CompressionTurn.initial(data, 0));
                    solver.v.track(new ShedMass.Frame(b, solver.v.modelArm, solver.v.jump), velocity);
                }
                double energy = a.energy() + b.energy();
                var linear = Replay.momentum(a).add(Replay.momentum(b));
                var spin = Replay.angular(a).add(Replay.angular(b));
                boolean turning = key == last && verify != null;
                boolean continued = Double.isNaN(expected);
                if (turning && shift == 0) CompressionTurn.refuseShortBudget(solver, a, b, continued ? 2 : 15);
                long start = System.nanoTime();
                var out = turning ? CompressionTurn.submit(solver, a, b, trace, !continued) : solver.step(a, b, DT, 32);
                long elapsed = System.nanoTime() - start;
                if (out == null) throw new AssertionError("refused sustained pair at " + key);
                Replay.check(energy - a.energy() - b.energy(), out.spent(), .01);
                Replay.check(out.materialWork(), out.spent(), .01);
                Replay.check(linear.distance(Replay.momentum(a).add(Replay.momentum(b))), 0, .001);
                // The host moves the surviving centres with a rotating arm.
                // Account for orbital transport separately from contact torque.
                spin.add(solver.u.displacement.cross(Replay.momentum(a), new Vector3d()));
                spin.add(solver.v.displacement.cross(Replay.momentum(b), new Vector3d()));
                Replay.check(spin.distance(Replay.angular(a).add(Replay.angular(b))), 0, .01);
                if (key < last) {
                    Replay.check(Double.parseDouble(header[1]), out.spent(), .01);
                    if (out.firstReceipt() != Integer.parseInt(header[5])
                            || out.receiptEnd() != Integer.parseInt(header[6]))
                        throw new AssertionError("drift at " + key);
                } else {
                    if (header.length != 1 || out.firstReceipt() != total
                            || out.receiptEnd() != (turning ? solver.receiptCount() : total)
                            || solver.localOverlaps(a, b) != 0 || out.passes() > 32)
                        throw new AssertionError("unresolved final load " + out);
                    if (!(out.spent() > 0)) throw new AssertionError("unpaid final contact");
                    if (shift == 0 && !continued) Replay.check(expected, out.spent(), .01);
                    if (verify != null) {
                        verify.check(solver, a, b, data);
                        System.out.printf("dv[%d]=%g time=%.3fms ", axis, shift, elapsed / 1e6);
                    }
                    System.out.println("sustained continuation " + trace + " " + out);
                }
            }
            if (file.readLine() != null) throw new AssertionError("unconsumed pair samples");
        }
    }
}
