package dev.voidcraft.adapter.vs.contact;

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
    private long probes, walks, targetPlacements, emptyRows;
    private final java.util.Set<TrialCell> visited = new java.util.HashSet<>();

    @Override
    Vector3d center(TrialCell c, Manifold.Body body, Pose pose, Geometry mode) {
        if (c.q.c.side() == 1) {
            targetPlacements++;
            visited.add(c);
        }
        return super.center(c, body, pose, mode);
    }


    private static final class CountingAxis extends Vector3d {
        long projections;

        @Override
        public double dot(org.joml.Vector3dc other) {
            projections++;
            return super.dot(other);
        }
    }
    private boolean exhaustive;

    @Override
    int nextTarget(int x, int y, int first, int last) {
        if (first > last) emptyRows++;
        return exhaustive ? first : super.nextTarget(x, y, first, last);
    }

    @Override
    void pairs(Manifold.Body a, Manifold.Body b) {
        walks++;
        super.pairs(a, b);
    }

    private void checkSeparated() throws Exception {
        var lines = Files.readAllLines(Path.of("approach30.txt"));
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        b.p.set(a.p).add(0, 0, 300);
        a.v.zero();
        b.v.set(0, 0, 100);
        var start = new Vector3d(b.p);
        var sentinel = new Vector3d(-99, -99, -99);
        l[0].q.center.set(sentinel);
        j.set(33, 0, -1);
        var step = step(a, b, 1. / 60, 1);
        if (step == null || step.spent() != 0 || j.lengthSquared() != 0
                || b.p.distance(start.fma(1. / 60, b.v)) > 1e-8)
            throw new AssertionError("free flight changed during drainage");
        if (inspect(a, b).raw() != 0 || nativeOverlaps(a, b) != 0)
            throw new AssertionError("invented overlap");
        if (walks != 0 || !l[0].q.center.equals(sentinel))
            throw new AssertionError("still visiting separated hulls during drainage");
        b.p.set(a.p).add(0, 0, 75);
        b.v.set(0, 0, -300);
        step(a, b, .5, 1);
        if (walks == 0) throw new AssertionError("skipped crossing with disjoint endpoints");
    }

    private OverlapScan(List<ContactMaterial.Cell> cells) {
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

    private boolean wide;

    @Override
    double sweepPad(double support, double drift, double range) {
        return wide ? 1.75 + PAD : super.sweepPad(support, drift, range);
    }

    private void collect(Manifold.Body a, Manifold.Body b) {
        var zero = new Vector3d();
        cached = false;
        contacts.clear();
        before.axes(a, b);
        u.set(a, 1. / 60, zero, zero, -1);
        v.set(b, 1. / 60, zero, zero, 1);
        pairs(a, b);
    }

    private static void same(List<Pair> first, List<Pair> second) {
        if (first.size() != second.size()) throw new AssertionError("different sweep count");
        for (int i = 0; i < first.size(); i++) {
            var a = first.get(i);
            var b = second.get(i);
            if (a.x().id != b.x().id || a.y().id != b.y().id || a.toi() != b.toi())
                throw new AssertionError("changed swept order or entry time at " + i);
        }
    }

    private static long swept(List<ContactMaterial.Cell> cells) throws Exception {
        var lines = Files.readAllLines(Path.of("approach100.txt"));
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        var solver = new OverlapScan(cells);
        var baseline = new OverlapScan(cells);
        baseline.wide = true;
        long candidates = 0, contacts = 0;
        for (int i = 0; i < 40; i++) {
            b.p.set(a.p).add(.1, i % 3 - 1, -46 + 2.35 * i);
            b.v.z = i % 2 == 0 ? 300 : -100;
            if (i == 17) b.spin.set(4, 2, -1);
            if (i == 21) b.spin.set(.3, -.4, .9);
            if (i >= 23) a.q.rotateX(-.025);
            if (i >= 12) b.q.rotateAxis(.043, new Vector3d(1, 2, 3).normalize());
            solver.collect(a, b);
            baseline.collect(a, b);
            same(baseline.close, solver.close);
            same(baseline.pairs, solver.pairs);
            candidates += solver.close.size();
            contacts += solver.pairs.size();
        }
        System.out.println("swept " + candidates + " " + contacts + " " + baseline.probes + " probes vs " + solver.probes);
        System.out.println("empty swept rows " + solver.emptyRows);
        if (candidates == 0 || contacts == 0 || 4 * solver.probes >= 3 * baseline.probes)
            throw new AssertionError("loose swept bounds");
        return solver.emptyRows;
    }

    public static void main(String[] args) throws Exception {
        var cells = new ArrayList<ContactMaterial.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("slide100.real.frame.gz")))))) {
            for (var line : input.lines().skip(3).toList()) {
                String[] c = line.split(" ");
                cells.add(ReplayMaterials.recorded(Integer.parseInt(c[0]), Integer.parseInt(c[1]),
                        Integer.parseInt(c[2]), Integer.parseInt(c[3]), c[4]));
            }
        }
        var lines = Files.readAllLines(Path.of("approach30.txt"));
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        var full = new OverlapScan(cells);
        var indexed = new OverlapScan(cells);
        full.exhaustive = true;
        checkApproaches(full);
        new OverlapScan(cells).checkSeparated();
        long emptySwept = swept(cells);
        for (int i = 0; i < 15; i++) indexed.grid.axes[i] = new CountingAxis();
        int hits = 0;
        long distinct = 0;
        for (int i = 0; i < 40; i++) {
            int count = full.localOverlaps(a, b);
            int unresolved = full.unresolved(a, b);
            indexed.visited.clear();
            var combined = indexed.inspect(a, b);
            distinct += indexed.visited.size();
            if (combined.raw() != count || combined.unresolved() != unresolved)
                throw new AssertionError("missed intersection at " + i);
            hits += count;
            b.p.fma(1. / 60, b.v);
            b.q.rotateAxis(.017, new Vector3d(1, 2, 3).normalize());
        }
        System.out.println("target placements " + indexed.targetPlacements + " for " + distinct);
        if (indexed.targetPlacements != distinct)
            throw new AssertionError("repeated target transform inside a fixed pose scan");
        long projections = 0;
        for (var axis : indexed.grid.axes) projections += ((CountingAxis) axis).projections;
        // The two body bases are fixed during a scan, even when many voxel pairs meet.
        if (projections > 40 * 15 * 6 * 2)
            throw new AssertionError("per-cell basis reprojection " + projections);
        if (hits == 0 || full.probes == 0) throw new AssertionError("incomplete exercise");
        System.out.println(hits + " hits, lattice probes " + full.probes + " vs " + indexed.probes);
        if (indexed.emptyRows + emptySwept > 0)
            throw new AssertionError("empty rows, swept " + emptySwept + ", overlap " + indexed.emptyRows);
        if (hits != 38703 || indexed.probes * 3 >= full.probes)
            throw new AssertionError("still visiting empty lattice positions");
    }
}
