package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Manifold.*;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

class Replay {
    static void check(double x, double y, double tolerance) {
        if (!Double.isFinite(x + y) || Math.abs(x - y) > tolerance)
            throw new AssertionError(x + " vs " + y);
    }

    static Vector3d momentum(Body a) {
        return new Vector3d(a.v).mul(a.mass);
    }

    static Vector3d angular(Body a) {
        return a.p.cross(momentum(a), new Vector3d()).add(a.I.transform(a.spin, new Vector3d()));
    }

    static Vector3d triple(double[] d, int i) {
        return new Vector3d(d[i], d[i + 1], d[i + 2]);
    }

    static Body body(String line) {
        var v = Arrays.stream(line.split(" ")).mapToDouble(Double::parseDouble).toArray();
        return new Body(
                triple(v, 1),
                triple(v, 14),
                new Quaterniond(v[10], v[11], v[12], v[13]),
                triple(v, 4),
                triple(v, 7),
                v[17],
                new Matrix3d().set(Arrays.copyOfRange(v, 18, 27)));
    }

    record BodyState(Vector3d position, Quaterniond orientation, Vector3d velocity, Vector3d spin) {
        BodyState(Body b) {
            this(new Vector3d(b.p), new Quaterniond(b.q), new Vector3d(b.v), new Vector3d(b.spin));
        }
    }

    record MaterialState(double remaining, Vector3d dimensions, Vector3d offset) {
        MaterialState(ContactSolver.TrialCell cell) {
            this(cell.q.left, new Vector3d(cell.q.size), new Vector3d(cell.q.shift));
        }
    }

    static void checkRetry(Body a, List<ContactMaterial.Cell> cells) {
        var m = new ContactSolver(cells);
        var x = m.l[0];
        var zero = new Vector3d();
        m.u.set(a, 1. / 60, zero, zero, -1);
        x.set(a, m.u);
        var expected = new ContactSolver.TrialCell(x.q);
        for (int i = 0; i < 3; i++) {
            if (!(x.trim(i, m.u.end[i], m.u, .15, 1) > 0))
                throw new AssertionError("unloaded retry fixture");
            m.u.set(a, 1. / 60, new Vector3d(300, -120, 0), new Vector3d(i, 70, 0), -1);
            x.retry(a, m.u);
            expected.set(a, m.u);
            if (!x.x.equals(expected.x) || !x.y.equals(expected.y) || x.left != expected.left
                    || !x.offset.equals(expected.offset) || !x.size.equals(expected.size))
                throw new AssertionError("stale cut on repeated projection");
        }
    }

    static void checkPressure(Body a, Body b, List<ContactMaterial.Cell> cells) {
        var m = new ContactSolver(cells);
        a.q.identity();
        b.q.identity();
        m.before.axes(a, b);
        m.grid.axes(a, b);
        for (int i = 0; i < 3; i++)
            m.u.start[i] = m.v.start[i] = m.u.end[i] = m.v.end[i] = m.before.axes[i];
        var x = m.l[0];
        var y = m.r[0];
        x.left = y.left = 1;
        x.size.set(1);
        y.size.set(1);
        y.x.set(0, 0, 1);
        y.y.set(0, 0, .78);
        m.normal.set(0, 0, 1);
        m.u.v.set(0, 0, 13.2);
        // The two cubes meet at the same face. Once one complete round
        // returns the identical point, further projections repeat it.
        class Widths extends Vector3d {
            int reads;
            @Override public double get(int axis) { reads++; return super.get(axis); }
        }
        var widths = new Widths();
        x.size = widths.set(1);
        m.at.set(0, 0, .5);
        m.projectPair(x, m.u, y, m.v, 0, 4);
        if (widths.reads > 3 || !m.at.equals(new Vector3d(0, 0, .5)))
            throw new AssertionError("repeated fixed pressure projection " + widths.reads);
        x.size = new Vector3d(1);
        for (double spin : new double[] {.001, -.001, .01, -.01}) {
            m.at.set(0, 0, .5);
            m.u.w.set(0, -spin, 0);
            m.shiftPressureCenter(x, y, 0, new Vector3d(spin, 0, 0), 0, 13.2 + .5 * Math.abs(spin));
            System.out.println(spin + " => " + m.at.x);
            double expected = spin / (12 * 13.2);
            if (Math.abs(m.at.x - expected) > Math.abs(expected) * .01)
                throw new AssertionError("full face linear pressure centroid");
        }
        for (int k = 0; k < 3; k++) {
            m.u.end[k] = new Vector3d(m.u.start[k]).rotateY(.38);
            m.v.end[k] = new Vector3d(m.v.start[k]).rotateX(-.24);
        }
        for (double t : new double[]{.23, .91, 0, .65, 1}) {
            x.size.set(.65, .14 + .3*t, .77);
            y.size.set(.38, .29, .31 + .4*t);
            for (int rounds : new int[]{3, 4}) {
                var expected = new Vector3d(.61, -.39, .91);
                m.at.set(expected);
                for (int pass = 0; pass < rounds; pass++) {
                    for (var block : new ContactSolver.TrialCell[]{x, y}) {
                        var pose = block == x ? m.u : m.v;
                        var center = new Vector3d(block.x).lerp(block.y, t);
                        var offset = new Vector3d(expected).sub(center);
                        for (int i = 0; i < 3; i++) {
                            var axis = new Vector3d(pose.start[i]).lerp(pose.end[i], t).normalize();
                            double dot = offset.dot(axis), width = block.size.get(i)*.5;
                            expected.fma(Math.min(width, Math.max(-width, dot)) - dot, axis);
                        }
                    }
                }
                m.projectPair(x, m.u, y, m.v, t, rounds);
                if (!expected.equals(m.at)) throw new AssertionError("pressure location changed during projection");
            }
        }
    }

    static void checkGrazing(Body a, Body b, List<ContactMaterial.Cell> cells) {
        var m = new ContactSolver(cells);
        a.q.identity();
        b.q.identity();
        m.before.axes(a, b);
        m.grid.axes(a, b);
        for (int i = 0; i < 3; i++)
            m.u.start[i] = m.v.start[i] = m.u.end[i] = m.v.end[i] = m.before.axes[i];
        m.prepare();
        var x = m.l[0];
        var y = m.r[0];
        x.left = y.left = 1;
        x.size.set(1);
        y.size.set(1);
        y.x.set(.9, 0, .999);
        y.y.set(1.1, 0, .8);
        double t = m.sweep(x, y);
        System.out.println(t + " through " + m.depart + " d " + m.depth);
        if (t != 0 || Math.abs(m.depth - .1005) > 1e-9 || Math.abs(m.depart - .5) > 1e-9)
            throw new AssertionError("departing edge discarded compression");
        y.y.set(1.1, 0, 1.01);
        if (m.sweep(x, y) <= 1) throw new AssertionError("separating slide");

        y.x.set(0, 0, .999);
        y.y.set(0, 0, .9995);
        if (m.unloading(x, y, Set.copyOf(m.close))) throw new AssertionError("untracked pair");
        m.active.add(x);
        m.active.add(y);
        if (m.unloading(x, y, Set.copyOf(m.close))) throw new AssertionError("unrelated candidates");
        m.close.add(new ContactSolver.Pair(x, y, 0));
        if (!m.unloading(x, y, Set.copyOf(m.close))) throw new AssertionError("opening reload interval");
        for (double z : new double[] {.998, .999, -.9995}) {
            y.y.z = z;
            if (m.unloading(x, y, Set.copyOf(m.close))) throw new AssertionError("invalid release at " + z);
        }
        y.x.z = .9;
        y.y.z = .92;
        if (m.unloading(x, y, Set.copyOf(m.close))) throw new AssertionError("beyond reload strain");

        // Both endpoints overlap less even if the supporting corner switches.
        // Only the case with the same withdrawing corner qualifies.
        y.x.z = 1;
        y.y.z = .9999;
        b.q.rotationY(.002);
        m.before.axes(a, b);
        for (int i = 0; i < 3; i++) {
            m.u.start[i] = m.before.axes[i];
            m.v.start[i] = m.before.axes[3 + i];
        }
        for (double turn : new double[] {.001, -.001, .003}) {
            b.q.rotationY(turn);
            m.grid.axes(a, b);
            for (int i = 0; i < 3; i++) {
                m.u.end[i] = m.grid.axes[i];
                m.v.end[i] = m.grid.axes[3 + i];
            }
            if (m.unloading(x, y, Set.copyOf(m.close)) != (turn == .001))
                throw new AssertionError("incorrect rotating support " + turn);
        }
    }

    static void checkEdges() {
        var a = new Vector3d[6];
        var b = new Vector3d[6];
        var rotation = new Quaterniond().rotationXYZ(.4, .5, .7);
        for (int i = 0; i < 6; i++) {
            a[i] = new Vector3d().setComponent(i % 3, 1);
            if (i >= 3) a[i].rotate(rotation);
            b[i] = new Vector3d(a[i]).rotateY(.001);
        }
        for (int axis = 6; axis < 15; axis++) {
            if (!ContactSolver.sameEdges(axis, a, b)) throw new AssertionError("stable edge changed");
        }
        for (int axis = 0; axis < 6; axis++) {
            if (!ContactSolver.sameCorner(axis, a, b)) throw new AssertionError("stable corner changed");
        }
        // A half turn about the first body's z axis preserves all endpoint
        // signs but two interpolated basis vectors collapse at half time.
        for (int i = 0; i < 6; i++) b[i].set(a[i]).rotateZ(Math.PI);
        if (ContactSolver.sameCorner(0, a, b) || ContactSolver.sameCorner(3, a, b))
            throw new AssertionError("interior corner switch");
        if (ContactSolver.sameEdges(8, a, b)) throw new AssertionError("interior edge switch");
        for (int i = 0; i < 6; i++) b[i].set(a[i % 3]);
        if (ContactSolver.sameEdges(6, a, b)) throw new AssertionError("parallel axes");
    }

    static void checkCarry(Body a, Body b, List<ContactMaterial.Cell> cells) {
        var m = new ContactSolver(cells);
        var x = m.l[0];
        var y = m.r[0];
        x.left = y.left = 1;
        x.size.set(1);
        y.size.set(1);
        for (double angle : new double[] {.001, .01, -.03, .09}) {
            a.q.identity();
            b.q.identity();
            m.before.axes(a, b);
            a.q.rotateZ(angle);
            b.q.rotateZ(angle);
            m.grid.axes(a, b);
            for (int i = 0; i < 3; i++) {
                m.u.start[i] = m.v.start[i] = m.before.axes[i];
                m.u.end[i] = m.v.end[i] = m.grid.axes[i];
            }
            m.prepare();
            y.x.set(1, 0, 0);
            y.y.set(y.x).rotate(a.q);
            double t = m.sweep(x, y);
            System.out.println("rotation " + angle + " enter " + t + " depth " + m.depth);
            if (t <= 1) throw new AssertionError("common rotation created crush");
        }
    }

    static void checkStalledPair() throws IOException {
        var input = Files.readAllLines(Path.of("stalled.txt"));
        var first = body(input.get(0));
        var second = body(input.get(1));
        var afterA = body(input.get(2));
        var afterB = body(input.get(3));
        if (ContactSolver.stalled(first, afterA, 1. / 60))
            throw new AssertionError("moving partner marked stale");
        if (!ContactSolver.stalled(second, afterB, 1. / 60))
            throw new AssertionError("frozen pose admitted as fresh crush");
        first.v.zero();
        first.spin.zero();
        if (ContactSolver.stalled(first, first, 1. / 60))
            throw new AssertionError("rest marked stale");
        // The host can continue to apply thrust during a load freeze.
        // A velocity change by itself is not evidence of any motion.
        afterB.v.z += .1;
        if (!ContactSolver.stalled(second, afterB, 1. / 60))
            throw new AssertionError("frozen ship gained travel from thrust");
        afterB.v.set(second.v);
        afterB.q.rotateY(.002);
        if (ContactSolver.stalled(second, afterB, 1. / 60))
            throw new AssertionError("rotation was integrated");
        var hull = new Envelope.Box(first.origin, new Vector3d(13.5, 5, 24));
        first.spin.set(0, .4, 0);
        if (!ContactSolver.stalled(first, first, 1. / 60, hull))
            throw new AssertionError("frozen rotating bow admitted as fresh crush");
        first.spin.set(0, .0001, 0);
        if (ContactSolver.stalled(first, first, 1. / 60, hull))
            throw new AssertionError("noise marked stale");
        second.q.set(-second.q.x, -second.q.y, -second.q.z, -second.q.w);
        afterB.q.set(-second.q.x, -second.q.y, -second.q.z, -second.q.w);
        if (!ContactSolver.stalled(second, afterB, 1. / 60, hull))
            throw new AssertionError("quaternion sign flip credited as motion");
    }

    static void checkInputFence(List<ContactMaterial.Cell> cells) throws IOException {
        var lines = Files.readAllLines(Path.of("approach30.txt"));
        for (String defect : List.of("interval", "mass", "origin", "rotation", "lever", "velocity", "inertia")) {
            var a = body(lines.get(0));
            var b = body(lines.get(1));
            var m = new ContactSolver(cells);
            double dt = 1. / 60;
            switch (defect) {
                case "interval" -> dt = Double.NaN;
                case "mass" -> b = new Body(b.p, b.origin, b.q, b.v, b.spin, 0, b.I);
                case "origin" -> a.origin.z = Double.NaN;
                case "rotation" -> b.q.set(0, 0, 0, 0);
                case "lever" -> m.u.drive = new ContactSolver.Pose.Drive(
                        a.spin, new Vector3d(Double.NaN), new Vector3d(), new Vector3d());
                case "velocity" -> b.v.y = Double.POSITIVE_INFINITY;
                case "inertia" -> a.inverse.m00(Double.NaN);
            }
            var first = new BodyState(a);
            var second = new BodyState(b);
            if (m.step(a, b, dt, 32) != null || hasImpulse(m) || m.receipts() != 0
                    || !first.equals(new BodyState(a)) || !second.equals(new BodyState(b)))
                throw new AssertionError("invalid host " + defect + " admitted or mutated");
        }
    }

    static void checkRotationForecast() throws IOException {
        List<String> rows;
        try (var reader =
                new BufferedReader(
                        new InputStreamReader(
                                new GZIPInputStream(
                                        Files.newInputStream(Path.of("spin.txt.gz")))))) {
            rows = reader.lines().toList();
        }
        if (rows.size() != 3 * 1772) throw new AssertionError("incomplete rotation sample");
        double peak = 0;
        for (int k = 0; k < rows.size(); k += 3) {
            var loads =
                    Arrays.stream(rows.get(k).split(" "))
                            .mapToDouble(Double::parseDouble)
                            .toArray();
            var ship = body(rows.get(k + 1));
            var rotation =
                    Arrays.stream(rows.get(k + 2).split(" "))
                            .mapToDouble(Double::parseDouble)
                            .toArray();
            var expected = new Quaterniond(rotation[0], rotation[1], rotation[2], rotation[3]);
            var pose = new ContactSolver.Pose();
            pose.drive =
                    new ContactSolver.Pose.Drive(
                            triple(loads, 2),
                            triple(loads, 5),
                            triple(loads, 8),
                            triple(loads, 11));
            pose.set(ship, 1. / 60, new Vector3d(), ship.I.transform(triple(loads, 14)), 1);
            var diff = pose.rot.difference(expected);
            peak =
                    Math.max(
                            peak,
                            2 * Math.sqrt(diff.x * diff.x + diff.y * diff.y + diff.z * diff.z));
        }
        System.out.println("peak rotation forecast error (radians) " + peak);
        check(peak, 0, 1e-10);
    }

    static void checkEnvelope(List<ContactMaterial.Cell> cells) throws IOException {
        var lines = Files.readAllLines(Path.of("approach30.txt"));
        for (var rotation : List.of(new Quaterniond(), new Quaterniond().rotateX(Math.PI / 2),
                new Quaterniond().rotateXYZ(.7, .2, .8))) {
            var a = body(lines.get(0));
            var b = body(lines.get(1));
            var solver = new ContactSolver(cells);
            b.p.sub(a.p).rotate(rotation).add(a.p);
            a.q.premul(rotation);
            b.q.premul(rotation);
            double gap = Envelope.clearance(solver, a, b);
            if (!(gap > .5 && gap < .8) || solver.nativeOverlaps(a, b) != 0)
                throw new AssertionError("missed pre-contact handoff, gap " + gap);
            // Original geometry, not the distance between the two current
            // centres of mass, decides whether native contact can resume.
            a.v.zero();
            b.v.set(a.p).sub(b.p).normalize();
            if (Envelope.release(solver, a, b, 0, 1. / 60, 0) > 0)
                throw new AssertionError("released on approach");
            b.v.negate();
            check(Envelope.release(solver, a, b, 0, 1. / 60, 0), gap, 1e-9);
            if (Envelope.release(solver, a, b, 1, 1. / 60, 0) > 0)
                throw new AssertionError("accepted spurious receipts");
            b.p.add(new Vector3d(0, 0, 1).rotate(rotation));
            if (solver.nativeOverlaps(a, b) == 0) throw new AssertionError("bad overlap fixture");
            // Move the mass centre outward while preserving every world
            // vertex. Cached admission radii now falsely indicate clearance.
            var offset = new Vector3d(0, 0, -18);
            b.origin.add(offset);
            b.p.add(offset.rotate(b.q));
            for (var c : solver.all) c.q.left = 0;
            solver.failureCount = solver.all.size();
            if (Envelope.release(solver, a, b, solver.failureCount, 1. / 60, 0) > 0)
                throw new AssertionError("stale admission radii cleared a native overlap");
            b.p.add(b.v.mul(5, new Vector3d()));
            if (Envelope.release(solver, a, b, solver.failureCount - 1, 1. / 60, 0) > 0)
                throw new AssertionError("released before final acknowledgement");
            if (!(Envelope.release(solver, a, b, solver.failureCount, 1. / 60, 0) > 0))
                throw new AssertionError("retained separated pair");
            b.p.sub(b.v.mul(5, new Vector3d()));
            if (!(Envelope.clearance(solver, a, b) < 0))
                throw new AssertionError("pending removals cannot clear native geometry");
        }
    }

    static void checkReload(List<ContactMaterial.Cell> cells) {
        var c = new ContactSolver(cells).l[0];
        // A surviving sliver with a nearly exhausted hardening range.
        double w = .3256250557502243;
        c.left = c.q.price * 2 * w;
        c.size.set(1, 1, w);
        if (!(c.ramp(w) > 0 && c.slope(2, 1) > 0 && Double.isFinite(c.slope(2, 1))))
            throw new AssertionError("instant full load at vanishing speed");
    }

    static void coast(List<ContactMaterial.Cell> cells, int speed) throws IOException {
        var lines = Files.readAllLines(Path.of("approach" + speed + ".txt"));
        var a = body(lines.get(0));
        var b = body(lines.get(1));
        var solver = new ContactSolver(cells);
        double energy = a.energy() + b.energy(), work = 0;
        var linear = momentum(a).add(momentum(b));
        var spin = angular(a).add(angular(b));
        boolean outward = false;
        for (int i = 0; i < 720; i++) {
            var result = solver.step(a, b, 1. / 60, 32);
            if (result == null) throw new AssertionError("rejected at " + i + " for " + speed);
            work += result.spent();
            check(energy - a.energy() - b.energy(), work, .01);
            check(solver.receipts(), work, .01);
            check(linear.distance(momentum(a).add(momentum(b))), 0, .001);
            check(spin.distance(angular(a).add(angular(b))), 0, .01);
            if (solver.localOverlaps(a, b) != 0)
                throw new AssertionError("residual overlap at " + i);
            if (!outward && b.v.z < a.v.z) {
                if (solver.failureCount == 0 || work <= 0) throw new AssertionError("dry reversal");
                outward = true;
            }
        }
        if (!outward) throw new AssertionError("no reversal in control run");
        System.out.println(
                speed
                        + " m/s coast after 720 steps, "
                        + solver.failureCount
                        + " failures and "
                        + solver.nativeOverlaps(a, b)
                        + " remaining native cube intersections");
    }

    static ContactSolver.Pose.Drive forecast(Body b, double[] recorded, int offset, double gravity) {
        int index = 3 * offset;
        var initial = triple(recorded, 6 + index);
        var force = b.v.sub(triple(recorded, index), new Vector3d())
                .add(0, gravity * .525 / 60, 0).mul(b.mass / .525 / b.I.m00());
        // Aerodynamic force contributes to velocity but does not act at
        // the drive lever. New captures append both world-space readings.
        if (recorded.length == 36) force.fma(-1. / 60 / b.I.m00(), triple(recorded, 30 + index));
        if (recorded.length == 40) {
            // The host still applies drive to its last acknowledged mass properties.
            double mass = recorded[36 + offset], inertia = recorded[38 + offset];
            force.set(b.v).sub(triple(recorded, index)).mul(mass / .525 / inertia)
                    .fma(-1. / 60 / inertia, triple(recorded, 30 + index));
        }
        if (recorded.length == 46) {
            double mass = recorded[36 + offset], inertia = recorded[38 + offset];
            var lever = b.p.sub(triple(recorded, 12 + index), new Vector3d());
            var extra = b.spin.sub(initial, new Vector3d()).cross(lever);
            force.set(b.v).sub(triple(recorded, 40 + index)).sub(extra)
                    .add(0, gravity * .525 / 60, 0).mul(mass / .525 / inertia)
                    .fma(-1. / 60 / inertia, triple(recorded, 30 + index));
        }
        return new ContactSolver.Pose.Drive(
                initial,
                triple(recorded, 18 + index),
                force,
                b.spin.sub(initial, new Vector3d()).div(.525));
    }

    // A partially crushed capture is an initial-value problem. Its remaining joules,
    // footprint and incoming motion were measured under the old slip law.
    static ContactMaterial.Cell recordedCell(int side, int x, int y, int z, String state) {
        var cell = ReplayMaterials.recorded(side, x, y, z, state);
        double slip = .375;
        if (state.contains("structural_rib") || state.contains("bulkhead_plating")) slip = 2300. / 6500;
        else if (state.contains("hull_plat")) slip = .4;
        else if (state.contains("viewport_panel")) slip = 240. / 850;
        // The old sampler missed the viewport alias (the viewport_panel row was present).
        long cost = state.startsWith("Block{voidcraft:viewport}") ? 1_600_000 : cell.cost();
        return new ContactMaterial.Cell(side, x, y, z, state,
                new ContactMaterial.Resistance(cost, slip));
    }

    record Outcome(BodyState a, BodyState b, StepResult result, List<MaterialState> cells, int overlaps) {}

    static void run(String tag) throws Exception {
        var reference = replay(tag, false);
        if (!reference.equals(replay(tag, true)))
            throw new AssertionError(tag + " remote cells changed the contact");
    }

    static boolean hasImpulse(ContactSolver m) {
        return m.sweptMass != 0 || m.inelastic != 0 || m.debrisEnergy != 0
                || List.of(m.j, m.torqueA, m.torqueB, m.groundMomentum, m.groundMoment,
                        m.rockMomentum, m.rockMoment).stream().anyMatch(v -> v.lengthSquared() != 0);
    }

    static Outcome replay(String tag, boolean remote) throws Exception {
        return replay(tag, remote, false, true);
    }

    static Outcome replay(String tag, boolean remote, boolean historical, boolean retain) throws Exception {
        return replay(tag, remote, historical, retain, 0);
    }

    static Outcome replay(String tag, boolean remote, boolean historical, boolean retain, double lateral)
            throws Exception {
        List<String> lines;
        try (var reader =
                new BufferedReader(
                        new InputStreamReader(
                                new GZIPInputStream(
                                        Files.newInputStream(Path.of(tag + ".real.frame.gz")))))) {
            lines = reader.lines().toList();
        }
        if (lines.size() != 4875) throw new AssertionError("incomplete sample");
        var a = body(lines.get(1));
        var b = body(lines.get(2));
        b.p.x += lateral;
        var cells = new ArrayList<ContactMaterial.Cell>();
        for (String line : lines.subList(3, lines.size())) {
            String[] v = line.split(" ");
            int side = Integer.parseInt(v[0]), x = Integer.parseInt(v[1]);
            int y = Integer.parseInt(v[2]), z = Integer.parseInt(v[3]);
            if (tag.equals("keel138") || tag.equals("keel132") || tag.equals("keel124") || tag.equals("keel121") || tag.equals("keel115") || tag.equals("keel114") || tag.equals("keel112") || tag.equals("keel23") || tag.equals("lock30") || tag.equals("spin42") || tag.equals("fall37") || tag.equals("lock31") || tag.equals("cargo130") || tag.equals("window100") || tag.equals("cpu100") || tag.equals("straight100")) {
                if (v.length != 14) throw new AssertionError("missing live resistance");
                var r = new ContactMaterial.Resistance(Long.parseLong(v[12]), Double.parseDouble(v[13]));
                cells.add(new ContactMaterial.Cell(side, x, y, z, v[4], r));
            } else {
                cells.add(recordedCell(side, x, y, z, v[4]));
            }
        }
        if (tag.equals("slide100") && !remote) {
            checkInputFence(cells);
            checkEnvelope(cells);
            checkReload(cells);
            if (Boolean.getBoolean("coast")) {
                var fresh = cells.stream().map(c -> ReplayMaterials.recorded(
                        c.side(), c.x(), c.y(), c.z(), c.state())).toList();
                coast(fresh, 30);
                coast(fresh, 100);
            }
            checkRetry(body(lines.get(1)), cells);
            checkPressure(body(lines.get(1)), body(lines.get(2)), cells);
            checkGrazing(body(lines.get(1)), body(lines.get(2)), cells);
            checkCarry(body(lines.get(1)), body(lines.get(2)), cells);
        }
        // Keep mass properties fixed and vary only the size of the geometry index.
        int original = cells.size();
        if (remote) {
            for (var c : List.copyOf(cells)) {
                if (c.side() == 1)
                    cells.add(new ContactMaterial.Cell(
                            1, c.x() - 8193, c.y() + 132, c.z() + 32769, c.state(), c.resistance()));
            }
        }
        var m =
                new ContactSolver(cells) {
                    final Set<Long> scheduled = new HashSet<>();
                    int sortSweeps;

                    @Override
                    boolean retainMateWork() {
                        return retain;
                    }

                    @Override
                    double reloadStroke(double initial, double end, double ramp) {
                        return historical ? end : super.reloadStroke(initial, end, ramp);
                    }

                    @Override
                    void pairs(Body left, Body right) {
                        super.pairs(left, right);
                        Map<Pair, Integer> order = new HashMap<>();
                        for (int i = 0; i < close.size(); i++) order.put(close.get(i), i);
                        for (int i = 1; i < pairs.size(); i++) {
                            var previous = pairs.get(i - 1);
                            var current = pairs.get(i);
                            if (previous.toi() > current.toi())
                                throw new AssertionError("out of order");
                            if (previous.toi() == current.toi() && order.get(new Pair(
                                    previous.x(), previous.y(), 0)) >= order.get(new Pair(
                                    current.x(), current.y(), 0)))
                                throw new AssertionError("unstable tied contact order");
                        }
                    }

                    @Override
                    boolean stillSeparate(TrialCell x, TrialCell y, int index) {
                        boolean skip = super.stillSeparate(x, y, index);
                        if (skip && super.sweep(x, y) <= 1)
                            throw new AssertionError("cached plane hid a swept contact");
                        return skip;
                    }

                    @Override
                    void sample(TrialCell x, TrialCell y) {
                        if (close.size() == 1) scheduled.clear();
                        long key = ((long) x.id << 32) | y.id;
                        if (scheduled.contains(key)) throw new AssertionError("rebuilt a scheduled pair");
                        int size = pairs.size();
                        super.sample(x, y);
                        if (pairs.size() > size) scheduled.add(key);
                    }

                    @Override
                    double sweep(TrialCell x, TrialCell y) {
                        long key = ((long) x.id << 32) | y.id;
                        if (!routing) sortSweeps++;
                        if (!routing && contacts.entry(key) != null)
                            throw new AssertionError("sorting repeated a known sweep");
                        return super.sweep(x, y);
                    }
                };
        for (var c : m.all.subList(0, original)) {
            var vals =
                    Arrays.stream(lines.get(c.id + 3).split(" "))
                            .skip(5)
                            .mapToDouble(Double::parseDouble)
                            .toArray();
            c.q.left = vals[0];
            c.q.size.set(triple(vals, 1));
            c.q.shift.set(triple(vals, 4));
            if (c.q.left == 0) m.failureCount++;
        }
        boolean measuredContact = switch (tag) {
            case "underside", "interlocked", "peel", "turn", "grazing", "pressure", "oblique", "reload", "slip", "seam", "sky100", "bearing100", "keel138", "keel132", "keel124", "keel121", "keel115", "keel114", "keel112", "keel23", "lock30", "lock31", "spin42", "fall37", "cargo130", "window100", "cpu100", "straight100" -> true;
            default -> false;
        };
        if (tag.equals("lane100") || measuredContact) {
            double gravity = measuredContact && !tag.equals("sky100") && !tag.equals("bearing100") && !tag.equals("cargo130") && !(tag.equals("window100") || tag.equals("cpu100") || tag.equals("straight100")) ? 10 : 0;
            double[] recorded =
                    Arrays.stream(lines.get(0).split(" "))
                            .skip(6)
                            .mapToDouble(Double::parseDouble)
                            .toArray();
            m.u.drive = forecast(a, recorded, 0, gravity);
            m.v.drive = forecast(b, recorded, 1, gravity);
            if (tag.equals("keel138")) {
                var loads = Files.readAllLines(Path.of(tag + ".loads.txt"));
                m.u.drive = WrenchTest.recorded(loads, "VCLOAD ADD 13224 26810 1 ")
                        .predict(triple(recorded, 6), a.q, 1./60, recorded[38]);
                m.v.drive = WrenchTest.recorded(loads, "VCLOAD ADD 13224 26810 2 ")
                        .predict(triple(recorded, 9), b.q, 1./60, recorded[39]);
            }
            if (tag.equals("keel132")) {
                var loads = Files.readAllLines(Path.of(tag + ".loads.txt"));
                m.u.drive = WrenchTest.recorded(loads, "VCLOAD ADD 12834 26390 1 ")
                        .predict(triple(recorded, 6), a.q, 1./60, recorded[38]);
                m.v.drive = WrenchTest.recorded(loads, "VCLOAD ADD 12834 26390 2 ")
                        .predict(triple(recorded, 9), b.q, 1./60, recorded[39]);
            }
        }
        // A remote target must not even be transformed while solving this contact.
        for (var c : m.all.subList(original, m.all.size())) {
            if (c.x != null) throw new AssertionError("eager trial for distant target");
            c.q.center.set(Double.NaN);
        }
        int initial = m.failureCount;
        double spent = m.receipts(), energy = a.energy() + b.energy();
        var pa = new BodyState(a);
        var pb = new BodyState(b);
        var stock = m.all.stream().map(MaterialState::new).toList();
        var impulse = momentum(a).add(momentum(b));
        var spin = angular(a).add(angular(b));
        if (m.step(a, b, 1. / 60, 1) != null
                || hasImpulse(m) || !pa.equals(new BodyState(a))
                || !pb.equals(new BodyState(b))
                || !stock.equals(m.all.stream().map(MaterialState::new).toList())
                || m.receiptCount() != 0 || initial != m.failureCount
                || m.receipts() != spent
                || a.energy() + b.energy() != energy)
            throw new AssertionError("rejected trial changed bodies or material");
        if (tag.equals("cpu100")) {
            // dual66 rejected the adapter response after convergence. A
            // refusal must leave the whole pre-impact state available.
            int[] calls = {0};
            var refused = m.step(a, b, 1. / 60, 32, work -> {
                if (!(work > 0 && hasImpulse(m))) throw new AssertionError("unfinished proposal");
                calls[0]++;
                return false;
            });
            if (refused != null || calls[0] != 1 || hasImpulse(m)
                    || !pa.equals(new BodyState(a)) || !pb.equals(new BodyState(b))
                    || !stock.equals(m.all.stream().map(MaterialState::new).toList())
                    || m.receiptCount() != 0 || initial != m.failureCount || spent != m.receipts())
                throw new AssertionError("adapter refusal committed a collision");
        }
        if (tag.equals("underside") && !remote) {
            // Displace the recorded lower vessel into the upper hull between callbacks.
            // The inherited penetration has no matching work or allowed reload history.
            b.p.y += .1;
            var displaced = new BodyState(b);
            int overlaps = m.localOverlaps(a, b);
            if (overlaps == 0) throw new AssertionError("missing inherited penetration");
            var bad = m.step(a, b, 1. / 60, 32);
            if (bad != null || hasImpulse(m) || !pa.equals(new BodyState(a)) || !displaced.equals(new BodyState(b))
                    || m.receiptCount() != 0 || initial != m.failureCount || spent != m.receipts()
                    || !stock.equals(m.all.stream().map(MaterialState::new).toList()))
                throw new AssertionError("committed invalid geometry " + bad + " survivors "
                        + m.unresolved(a, b) + " edits " + (m.failureCount - initial));
            b.p.set(pb.position());
        }
        long start = System.nanoTime();
        m.sortSweeps = 0;
        var result = m.step(a, b, 1. / 60, 32);
        // Flight 138 already reached this sample with 125 intersections.
        // It cannot be retroactively repaired by a tensile impulse. TrackedPath
        // requires the preceding callback to prevent the bad state instead.
        if (tag.equals("keel138")) {
            if (result != null || initial != 1376 || m.localOverlaps(a,b) != 125 || hasImpulse(m)
                    || !pa.equals(new BodyState(a)) || !pb.equals(new BodyState(b))
                    || initial != m.failureCount || m.receiptCount() != 0 || m.receipts() != spent
                    || !stock.equals(m.all.stream().map(MaterialState::new).toList()))
                throw new AssertionError("unpaid inherited overlap was silently accepted");
            return new Outcome(pa, pb, null, stock.subList(0, original), 125);
        }
        // The unoptimized interlock repeatedly swept empty gaps for ordering.
        // Allow a fresh search plus one change of separating plane on average.
        if (tag.equals("straight100") && m.sortSweeps > 2 * m.close.size())
            throw new AssertionError(m.sortSweeps + " ordering sweeps for " + m.close.size() + " candidates");
        double ms = (System.nanoTime() - start) / 1e6;
        if (result == null || !(result.spent() > 0))
            throw new AssertionError("failed physical solve at " + lines.get(0));
        check(energy - a.energy() - b.energy(), result.spent(), .001);
        check(m.receipts() - spent, result.spent(), .001);
        if (initial + m.receiptCount() != m.failureCount)
            throw new AssertionError("published historical losses or missed a new one");
        check(impulse.distance(momentum(a).add(momentum(b))), 0, .001);
        check(spin.distance(angular(a).add(angular(b))), 0, .01);
        for (var c : m.all.subList(original, m.all.size()))
            if (c.x != null || !Double.isNaN(c.q.center.x))
                throw new AssertionError("transformed distant target cell");
        if (measuredContact) {
            // The host moved both bodies between callbacks. Receding surfaces
            // must not be charged through a tensile impulse.
            int expected = switch (tag) {
                case "underside" -> historical ? 2 : 4;
                case "reload" -> 10;
                case "cpu100" -> 11;
                case "interlocked", "turn", "seam", "keel23" -> 1;
                case "keel112" -> 10;
                case "keel114" -> 2;
                case "keel115" -> 1;
                case "keel121" -> 3;
                case "keel124" -> 24;
                default -> 0;
            };
            var audit = m.inspect(a, b);
            if (audit.raw() != expected || audit.unresolved() != 0
                    || m.localOverlaps(a, b) != audit.raw() || m.unresolved(a, b) != audit.unresolved())
                throw new AssertionError("unresolved contact after the measured step " + audit);
            if (tag.equals("keel121")) {
                var key = new ContactSolver.Pair(m.all.get(2295), m.all.get(4709), 0);
                var residual = m.reloading.remove(key);
                if (residual == null || !(residual > 0 && residual <= .003991943)
                        || m.unresolved(a, b) != 1)
                    throw new AssertionError("overstressed plate left above its reload limit");
                m.reloading.put(key, residual);
            }
            if (tag.equals("keel115")) {
                // Limiting axis changed during the step. No other contact
                // may borrow the residual allowed for these two plates.
                var key = new ContactSolver.Pair(m.all.get(2015), m.all.get(4392), 0);
                var residual = m.reloading.remove(key);
                if (residual == null || !(residual > 0 && residual < .004) || m.unresolved(a, b) != 1)
                    throw new AssertionError("missing proof for rotating reload");
                m.reloading.put(key, residual);
            }
            if (tag.equals("keel114")) {
                var key = new ContactSolver.Pair(m.all.get(2172), m.all.get(4481), 0);
                var residual = m.reloading.remove(key);
                if (residual == null || !(residual > 0 && residual < .001928989)
                        || m.unresolved(a, b) != 1 || result.receiptEnd() != 0)
                    throw new AssertionError("unsupported interlocked plate");
                m.reloading.put(key, residual);
            }
            if (tag.equals("cpu100")) {
                var key = new ContactSolver.Pair(m.all.get(1417), m.all.get(3815), 0);
                Double residual = m.reloading.remove(key);
                // 141.76 micrometres inherited, 138.78 micrometres of
                // elastic travel. Require recovery and a pair-specific record.
                if (residual == null || residual <= 0 || residual >= .00013878
                        || m.unresolved(a, b) == 0)
                    throw new AssertionError("uncertified residual on overloaded plate");
                m.reloading.put(key, residual);
            }
            if (tag.equals("keel124")) {
                var x = m.all.get(1590);
                var y = m.all.get(3886);
                var candidates = Set.copyOf(m.close);
                if (!m.unloading(x, y, candidates) || result.receiptEnd() != 0)
                    throw new AssertionError("lost withdrawing corner");
                var finish = new Vector3d(y.y);
                var axis = m.grid.axes[1];
                double sign = Math.signum(axis.dot(y.y.sub(x.y, new Vector3d())));
                y.y.fma(-sign * .00001, axis);
                if (m.unloading(x, y, candidates)) throw new AssertionError("unresolved strain");
                y.y.set(finish).fma(-sign * .00017, axis);
                if (m.unloading(x, y, candidates)) throw new AssertionError("closing accepted");
                y.y.set(finish);
                for (var plate : List.of(x, y)) {
                    double saved = plate.q.left;
                    plate.q.left = plate.q.price;
                    if (m.unloading(x, y, candidates)) throw new AssertionError("no prior crush");
                    plate.q.left = saved;
                }
            }
            if (tag.equals("keel23") || tag.equals("keel112")) {
                var x = m.all.get(tag.equals("keel112") ? 946 : 1845);
                var y = m.all.get(tag.equals("keel112") ? 3523 : 4244);
                var candidates = Set.copyOf(m.close);
                if (!m.unloading(x, y, candidates)) throw new AssertionError("lost receding edges");
                for (var edge : List.of(x, y)) {
                    double saved = edge.q.left;
                    edge.q.left = edge.q.price;
                    if (m.unloading(x, y, candidates))
                        throw new AssertionError("accepted previously intact edge");
                    edge.q.left = saved;
                }
                var end = new Vector3d(y.y);
                y.y.set(y.x).sub(x.x).add(x.y);
                if (m.unloading(x, y, candidates))
                    throw new AssertionError("accepted unsupported withdrawal");
                y.y.set(end);
            }
            if (!historical && (tag.equals("reload") || tag.equals("underside") || tag.equals("seam"))) {
                // No blanket permission for overlapped material. Remove
                // this step's evidence and require the guard to reject.
                m.reloading.clear();
                // Under shared loading the four underside contacts are receding
                // even without reload credit. Keep the prior paid case as a control.
                int remaining = tag.equals("reload") ? 5 : tag.equals("underside") && retain ? 0 : 1;
                if (m.unresolved(a, b) != remaining)
                    throw new AssertionError("lost pair-specific reload guard");
            }
            if (m.nativeOverlaps(a, b) == 0 || Envelope.clearance(m, a, b) > 0)
                throw new AssertionError("premature release");
        } else if (m.localOverlaps(a, b) != 0 || m.nativeOverlaps(a, b) <= 0)
            throw new AssertionError("bad clearance");
        System.out.println(
                tag
                        + " "
                        + result
                        + " "
                        + ms
                        + " ms, "
                        + m.nativeOverlaps(a, b)
                        + " native intersections");
        for (var c : m.all.subList(original, m.all.size()))
            if (!stock.get(c.id).equals(new MaterialState(c)))
                throw new AssertionError("distant geometry was crushed");
        return new Outcome(new BodyState(a), new BodyState(b), result,
                m.all.subList(0, original).stream().map(MaterialState::new).toList(),
                m.nativeOverlaps(a, b));
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1) { checkEdges(); run(args[0]); return; }
        checkStalledPair();
        checkRotationForecast();
        checkEdges();
        var ramp = new ContactSolver(List.of(ReplayMaterials.recorded(1, 0, 0, 0, "Block{minecraft:stone}")));
        // At closure tending to zero the new stroke must tend to the
        // incremental motion, not an unbounded multiple of it. In particular
        // the work of a loaded pair cannot generate a finite jump in impulse.
        for (double initial : new double[] {.0004, .003, .0019289889474283228}) {
            double rampLimit = initial < .002 ? .0020641122587016607 : .004;
            double added = Math.min(initial, rampLimit - initial) * 1e-7;
            double end = initial + added;
            check(ramp.reloadStroke(initial, end, rampLimit) / (end - initial), 1, 1e-5);
        }
        for (double initial : new double[] {.0004, .003}) {
            double end = Math.min(.004, 2 * initial);
            check(ramp.reloadStroke(initial, initial, .004), 0, 0);
            check(ramp.reloadStroke(initial, end, .004), end, 0);
            check(ramp.reloadStroke(initial, Math.nextDown(end), .004), end, 1e-12);
            double previous = 0;
            for (int k = 1; k <= 100; k++) {
                double next = initial + (end - initial) * k / 100;
                double trim = ramp.reloadStroke(initial, next, .004);
                if (!(trim > previous && trim <= next && next - trim < initial))
                    throw new AssertionError("nonmonotone reload");
                previous = trim;
            }
        }
        run("bearing100");
        run("lock30");
        run("lock31");
        run("fall37");
        run("spin42");
        run("cargo130");
        check(ContactSolver.departingFraction(.02, 0, 1), .01, 1e-12);
        check(ContactSolver.departingFraction(.02, 0, .04), .25, 1e-12);
        check(ContactSolver.departingFraction(2, 0, 1), .75, 1e-12);
        check(ContactSolver.departingFraction(1, 1, 1), 1, 1e-12);
        check(ContactSolver.departingFraction(0, 0, 1), 0, 1e-12);
        run("window100");
        run("cpu100");
        run("straight100");
        // A micrometre of lateral displacement after the same 1,665 failures
        // exhausted all 32 trials even after the nominal replay converged.
        for (double dx : new double[] {-1e-6, 1e-6}) {
            var nearby = replay("straight100", false, false, true, dx);
            if (!(nearby.result().materialWork() > 0) || nearby.result().receiptEnd() != 0)
                throw new AssertionError("lost bearing reaction or duplicate failure");
        }
        run("keel23");
        run("keel112");
        run("keel114");
        run("keel115");
        run("keel121");
        run("keel124");
        run("keel132");
        run("keel138");
        run("sky100");
        run("seam");
        run("slip");
        run("reload");
        run("oblique");
        run("pressure");
        run("grazing");
        run("turn");
        run("peel");
        run("interlocked");
        replay("underside", false, true, false);
        replay("underside", false, false, false);
        run("underside");
        run("lane100");
        run("lift100");
        run("arm100");
        run("stable100");
        run("slide100");
        run("press100");
    }
}
