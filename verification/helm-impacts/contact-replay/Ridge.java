package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Manifold.*;
import static dev.voidcraft.verification.contact.Replay.*;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.nio.file.*;
import java.util.*;

class Ridge {
    private static final class TracedSolver extends ContactSolver {
        final com.sun.management.ThreadMXBean bean;
        long loadBytes;
        long loads;
        long rockFirst, hullFirst;

        @Override
        void firstFailure(double depth, double a, double b, double maxA, double maxB,
                          double hullForce, double rockForce) {
            if (!(a > 0 && b > 0 && a <= maxA && b <= maxB && a + b <= depth + 1e-10))
                throw new AssertionError("impossible stroke " + a + " " + b + " / " + depth);
            if (!(Math.abs(hullForce - rockForce) < 1e-6 * Math.max(1, Math.max(hullForce, rockForce))))
                throw new AssertionError("force mismatch " + hullForce + " " + rockForce);
            if (a == maxA) hullFirst++;
            if (b == maxB) rockFirst++;
        }

        long queries, wasted;
        boolean sweeping;

        @Override
        void pairs(Body a, Body b) {
            sweeping = true;
            super.pairs(a, b);
            sweeping = false;
        }

        @Override
        TrialCell at(int i, int j, int k) {
            var target = super.at(i, j, k);
            if (sweeping) {
                queries++;
                if (target == null || target.q.left == 0) wasted++;
            }
            return target;
        }

        TracedSolver(List<ReplayMaterials.Cell> cells) {
            super(cells);
            var runtime = java.lang.management.ManagementFactory.getThreadMXBean();
            bean = runtime instanceof com.sun.management.ThreadMXBean b && b.isThreadAllocatedMemoryEnabled()
                    ? b : null;
        }

        @Override
        void preconditionContact(double scale, double ratio) {
            loads++;
            super.preconditionContact(scale, ratio);
        }

        @Override
        double solve(double dt) {
            if (bean == null) return super.solve(dt);
            long id = Thread.currentThread().getId();
            long start = bean.getThreadAllocatedBytes(id);
            double answer = super.solve(dt);
            loadBytes += bean.getThreadAllocatedBytes(id) - start;
            return answer;
        }
    }

    static double inventory(ContactSolver m) {
        double mass = 0;
        for (var c : m.r)
            if (c.q.left > 0)
                mass += ContactSolver.density(c.q.c.state()) * c.q.size.x * c.q.size.y * c.q.size.z;
        return mass;
    }

    private static List<String> compressed(String file) throws java.io.IOException {
        try (var input =
                new java.io.BufferedReader(
                        new java.io.InputStreamReader(
                                new java.util.zip.GZIPInputStream(
                                        Files.newInputStream(Path.of(file + ".gz"))),
                                java.nio.charset.StandardCharsets.UTF_8))) {
            return input.lines().toList();
        }
    }

    public static void main(String[] args) throws Exception {
        run(false);
        run(true);
    }

    private static void run(boolean lower) throws Exception {

        var cells = new ArrayList<ReplayMaterials.Cell>();
        for (var row : compressed("hull.txt")) {
            var c =
                    Arrays.stream(row.split("=")[0].split(","))
                            .mapToInt(Integer::parseInt)
                            .toArray();
            cells.add(
                    Replay.recordedCell(
                            0, c[0], c[1], c[2], row.substring(row.indexOf('=') + 1)));
        }
        for (var row : compressed("terrain.tsv")) {
            var s = row.split(" ");
            int x = Integer.parseInt(s[0]), y = Integer.parseInt(s[1]), z = Integer.parseInt(s[2]);
            if (x < -2192
                    || x > -2153
                    || (lower ? (y < 118 || y > 146) : y < 140)
                    || Set.of("grass", "water", "glow_lichen").contains(s[3])) continue;
            cells.add(Replay.recordedCell(1, x, y, z, "Block{minecraft:" + s[3] + "}"));
        }
        // Input pose and velocity at the start of HELMSTEP 40946 of ridge flight 17.
        var a =
                new Body(
                        new Vector3d(-2172.281234802532, 160.02562370693897, -2675.2245131217082),
                        new Vector3d(-28669951.53864784, 132.291496118357, 12290050.193019288),
                        new Quaterniond(
                                -0.0054611070658788525,
                                -0.007713400404007326,
                                -3.9876032789749786E-5,
                                0.9999553380895192),
                        new Vector3d(-0.36753929180122213, 0.13811223349193824, 133.81800041315728),
                        new Vector3d(
                                -0.0019750640515944773,
                                -0.0061927230733497705,
                                -1.503206725175961E-6),
                        7265200,
                        new Matrix3d().scaling(831520802.9293112));
        // The lower synthetic control starts just outside the survey.
        if (lower) a.p.set(a.p.x, 132, -2713);
        var at = new Vector3d(-2172, 154, -2600);
        var b =
                new Body(
                        at,
                        at,
                        new Quaterniond(),
                        new Vector3d(),
                        new Vector3d(),
                        Double.POSITIVE_INFINITY,
                        new Matrix3d());
        b.inverse.zero();
        var m = new TracedSolver(cells);
        // Acquiring a ground pair must only visit terrain within reach of this hull.
        var far = Arrays.stream(m.r)
                .max(Comparator.comparingDouble(t -> t.q.c.z())).orElseThrow();
        if (far.q.c.z() - a.p.z < 50) throw new AssertionError("incomplete terrain survey");
        far.q.center.set(Double.NaN);
        if (!(Envelope.clearance(m, a, b) > 0)) throw new AssertionError("no approach margin");
        if (!Double.isNaN(far.q.center.x))
            throw new AssertionError("ground clearance traversed distant terrain");
        int warm = m.localOverlaps(a, b);
        System.out.println("initial " + m.l.length + " " + m.r.length + " overlaps " + warm);
        if (m.l.length != 2436 || m.r.length != (lower ? 30348 : 6121) || warm != 0)
            throw new AssertionError("invalid geometry");
        double initial = inventory(m);
        var p = momentum(a);
        var h = angular(a);
        double e = a.energy();
        double work = 0, thrown = 0, heat = 0, mass = 0;
        for (int i = 0; i < (lower ? 50 : 33); i++) {
            var out = m.step(a, b, 1. / 60, 32);
            if (out == null) throw new AssertionError("refused at " + i);
            work += out.spent();
            thrown += m.debrisEnergy;
            heat += m.inelastic;
            mass += m.sweptMass;
            if (m.debrisEnergy < 0 || m.inelastic < 0 || m.sweptMass < 0)
                throw new AssertionError("negative result");
            check(initial - inventory(m), mass, .00001);
            p.sub(m.rockMomentum).sub(m.groundMomentum);
            h.sub(at.cross(m.rockMomentum, new Vector3d())).sub(m.rockMoment);
            h.sub(at.cross(m.groundMomentum, new Vector3d())).sub(m.groundMoment);
            check(p.distance(momentum(a)), 0, .001);
            check(h.distance(angular(a)), 0, .01);
            check(e - a.energy(), work, .01);
            check(m.receipts() + thrown + heat, work, .01);
            if (!at.equals(b.p) || !b.v.equals(new Vector3d()) || !b.spin.equals(new Vector3d()))
                throw new AssertionError("moving foundation");
            if (m.localOverlaps(a, b) != 0) throw new AssertionError("intersected on step " + i);
            long hull = Arrays.stream(m.l).filter(c -> c.q.left == 0).count();
            System.out.println(
                    i
                            + " "
                            + a.p.z
                            + " "
                            + a.v.z
                            + " "
                            + work
                            + " "
                            + hull
                            + " "
                            + (m.failureCount - hull)
                            + " "
                            + out.passes());
        }
        System.out.println(
                "mass "
                        + mass
                        + " thrown "
                        + thrown
                        + " heat "
                        + heat
                        + " material "
                        + m.receipts());
        if (!(mass > 0 && thrown > 0 && heat > 0))
            throw new AssertionError("terrain has no inertia");
        if (lower
                && (a.v.z >= 120
                        || Arrays.stream(m.l).noneMatch(c -> c.q.left == 0)
                        || Arrays.stream(m.r)
                                .noneMatch(c -> c.q.left == 0 && c.q.c.state().contains("stone}"))))
            throw new AssertionError("missing rock, hull or braking");
        if (lower && (m.rockFirst == 0 || m.hullFirst == 0))
            throw new AssertionError("missing first failure direction");
        for (int id = 0; id < m.receiptCount(); id++) {
            var cell = m.failure(id);
            if (cell.side() == 0) continue;
            if (m.terrainReceipt(cell.x(), cell.y(), cell.z(), id) != -1
                    || m.terrainReceipt(cell.x(), cell.y(), cell.z(), id + 1) != id)
                throw new AssertionError("wrong publication boundary at " + id);
        }
        for (var target : m.r) {
            var cell = target.q.c;
            int index = m.terrainReceipt(cell.x(), cell.y(), cell.z(), m.receiptCount());
            if (index >= 0 ? m.failure(index) != cell : target.q.left == 0)
                throw new AssertionError("wrong terrain receipt");
        }
        if (m.terrainReceipt(Integer.MAX_VALUE, 0, Integer.MIN_VALUE, m.receiptCount()) != -1)
            throw new AssertionError("overflow aliased a terrain cell");
        if (!lower && a.v.z < 130)
            throw new AssertionError("excessive braking on the grazing track");
        if (lower && m.bean != null) {
            System.out.println("load pass " + m.loadBytes + " bytes for " + m.loads + " evaluations");
            if (m.loads == 0 || m.loadBytes < 0 || m.loadBytes > 128 * m.loads)
                throw new AssertionError("excess temporary allocation in the pressure loop");
        }
        System.out.println("swept lookups " + m.queries + " empty or failed " + m.wasted);
        if (m.queries == 0 || m.wasted > 0) throw new AssertionError("visiting empty or failed terrain");
        if (work <= 0 || m.failureCount == 0)
            throw new AssertionError("no contact in surveyed cells");
    }
}
