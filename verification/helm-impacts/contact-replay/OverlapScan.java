package dev.voidcraft.verification.contact;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.joml.Vector3d;

/** Compare the repeated handoff checks on two stock hulls against the separate scans. */
final class OverlapScan extends ContactSolver {
    private long probes;

    private OverlapScan(List<ReplayMaterials.Cell> cells) {
        super(cells);
    }

    @Override
    TrialCell at(int i, int j, int k) {
        var cell = super.at(i, j, k);
        probes++;
        return cell;
    }

    private static void checkApproaches(ContactSolver solver) throws Exception {
        var lines = Files.readAllLines(Path.of("miss.txt"));
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        if (!(a.p.distance(b.p) < 2 * 27.721 + 5)) throw new AssertionError("not a sphere candidate");
        for (int step = 0; step < 220; step++) {
            if (Envelope.mayMeet(solver, a, b, 3. / 60, 5))
                throw new AssertionError("claimed the measured 40 m lateral miss");
            b.p.fma(1. / 60, b.v);
        }
        for (int speed : new int[]{30, 100}) {
            lines = Files.readAllLines(Path.of("approach" + speed + ".txt"));
            a = Replay.body(lines.get(0));
            b = Replay.body(lines.get(1));
            if (!Envelope.mayMeet(solver, a, b, 3. / 60, 5))
                throw new AssertionError("lost the approaching hulls");
            b.p.set(a.p).add(-40, 0, 0);
            a.v.zero();
            b.v.set(300, 0, 0);
            if (!Envelope.mayMeet(solver, a, b, .15, 0))
                throw new AssertionError("missed fast crossing");
            b.v.zero();
            b.spin.set(0, 10, 0);
            if (!Envelope.mayMeet(solver, a, b, .25, 0))
                throw new AssertionError("missed a rotating bow");
        }
    }

    public static void main(String[] args) throws Exception {
        var cells = new ArrayList<ReplayMaterials.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("slide100.real.frame.gz")))))) {
            for (var line : input.lines().skip(3).toList()) {
                String[] c = line.split(" ");
                cells.add(new ReplayMaterials.Cell(Integer.parseInt(c[0]), Integer.parseInt(c[1]),
                        Integer.parseInt(c[2]), Integer.parseInt(c[3]), c[4]));
            }
        }
        var lines = Files.readAllLines(Path.of("approach30.txt"));
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        var full = new OverlapScan(cells);
        var indexed = new OverlapScan(cells);
        checkApproaches(full);
        int hits = 0;
        for (int i = 0; i < 40; i++) {
            int count = full.localOverlaps(a, b);
            int unresolved = full.unresolved(a, b);
            var combined = indexed.inspect(a, b);
            if (combined.raw() != count || combined.unresolved() != unresolved)
                throw new AssertionError("missed intersection at " + i);
            hits += count;
            b.p.fma(1. / 60, b.v);
            b.q.rotateAxis(.017, new Vector3d(1, 2, 3).normalize());
        }
        if (hits == 0 || full.probes == 0) throw new AssertionError("incomplete exercise");
        System.out.println(hits + " hits, lattice probes " + full.probes + " vs " + indexed.probes);
        if (indexed.probes * 2 != full.probes) throw new AssertionError("duplicate audit traversal");
    }
}
