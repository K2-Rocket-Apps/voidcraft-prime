package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Replay.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Test static equilibrium using the surviving material before drop5 callback 30416. */
final class Rest {
    public static void main(String[] args) throws Exception {
        // Linearly increasing pressure on a triangle, a trapezoid and
        // the same fully bearing face as the plane solution.
        check(ContactSolver.partialCentroid(1, 1, .5), .75, 1e-12);
        check(ContactSolver.partialCentroid(-1, 1, .5), -.75, 1e-12);
        check(ContactSolver.partialCentroid(1, 0, .75), .5, 1e-12);
        check(ContactSolver.partialCentroid(0, 1, .75), 0, 1e-12);
        check(ContactSolver.partialCentroid(1, 1, 2 - 1e-12), 1./6, 1e-12);
        check(ContactSolver.partialCentroid(1, .5, 1), 13./28, 1e-12);
        check(ContactSolver.partialCentroid(.5, 1, 1), 3./14, 1e-12);
        for (double rise : new double[]{-1, -.35, .35, 1}) {
            double other = 1.35 - Math.abs(rise);
            for (double depth : new double[]{.2, .35, .7, 1, 1.1, 1.35, 1.6})
                quadrature(rise, other, depth);
            for (double d : new double[]{.35, 1, 1.35})
                check(ContactSolver.partialCentroid(rise, other, d - 1e-10),
                        ContactSolver.partialCentroid(rise, other, d + 1e-10), 1e-9);
        }
        run("floor198", 1779, 0, true);
        run("floor199", 1673, 0, true);
        run("floor200", 1677, 0, true);
        run("floor201", 2194, 0, true);
        run("floor202", 1627, 0, true);
        run("floor203", 1881, 0, true);
        run("floor137", 1298, 0, true);
        run("floor135", 951, 0, true);
        run("floor135", 951, 0, true, true);
        run("floor134", 1102, 0, true);
        run("floor130", 1031, 0, true);
        run("floor127", 920, 0, true);
        run("floor126", 797, 0, true);
        var mixed = run("floor123", 961, 0, true);
        var flat = run("floor123", 961, 0);
        check(mixed.v.distance(flat.v), 0, 1e-8);
        check(mixed.spin.distance(flat.spin), 0, 1e-8);
        run("floor119", 758);
        run("floor119", 758, 0, true);
        run("floor113", 758);
        check(ContactSolver.supportSign(1, -1), -.5, 1e-12);
        check(ContactSolver.supportSign(-1, 1), .5, 1e-12);
        check(ContactSolver.supportSign(0, 1), 1, 1e-12);
        check(ContactSolver.supportSign(-1, 0), -1, 1e-12);
        check(ContactSolver.supportSign(0, 0), 0, 1e-12);
        run("keelrest", 826);
        run("lean", 754);
        run("bank", 896);
        run("heel", 756);
        run("pivot", 790);
        run("wreck", 528);
        run("berth", 651);
        run("rest", 598);
        run("rest", 598, 0, true);
        run("corner", 454);
        run("roll", 801);
        run("plunge", 917);
        run("brake", 564);
        run("settle", 582);
        var reference = run("tumble", 666, 0);
        for (double shift : new double[] {-.37, .19, .51}) {
            var other = run("tumble", 666, shift);
            check(reference.v.distance(other.v), 0, 1e-8);
            check(reference.spin.distance(other.spin), 0, 1e-8);
        }
    }

    private static void run(String tag, int count) throws Exception {
        run(tag, count, 0);
    }

    private static Manifold.Body run(String tag, int count, double shift) throws Exception {
        return run(tag, count, shift, false);
    }

    private static Manifold.Body run(String tag, int count, double shift, boolean pads) throws Exception {
        return run(tag, count, shift, pads, false);
    }

    private static Manifold.Body run(String tag, int count, double shift, boolean pads, boolean blocked) throws Exception {
        var d = Arrays.stream(Files.readAllLines(Path.of(tag + ".txt")).get(0).trim().split(" "))
                .mapToDouble(Double::parseDouble).toArray();
        boolean history = tag.startsWith("floor") || tag.equals("wreck") || tag.equals("pivot") || tag.equals("heel") || tag.equals("lean") || tag.equals("bank");
        var a = new Manifold.Body(triple(d, 1), triple(d, 27), new Quaterniond(d[30], d[31], d[32], d[33]),
                new Vector3d(), new Vector3d(), d[25], new Matrix3d().scale(history ? d[34] : d[26]));
        a.p.add(shift, 0, -shift);
        boolean live = history || tag.equals("tumble") || tag.equals("berth") || tag.equals("keelrest");
        var cells = new ArrayList<ContactMaterial.Cell>();
        var states = new ArrayList<double[]>();
        try (var reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of(tag + ".cells.gz")))))) {
            for (var row : reader.lines().toList()) {
                var c = row.split(" ");
                int x = Integer.parseInt(c[0]), y = Integer.parseInt(c[1]), z = Integer.parseInt(c[2]);
                if (live) {
                    var price = new ContactMaterial.Resistance(Long.parseLong(c[11]), Double.parseDouble(c[12]));
                    cells.add(new ContactMaterial.Cell(0, x, y, z, c[3], price));
                } else cells.add(Replay.recordedCell(0, x, y, z, c[3]));
                states.add(Arrays.stream(c).skip(4).mapToDouble(Double::parseDouble).toArray());
            }
        }
        int half = live ? 64 : 32;
        int low = live ? -96 : 0;
        int high = live ? 256 : 128;
        var grass = ContactMaterial.Resistance.sampled(new dev.voidcraft.domain.collision.CollisionMaterialPort.Sample(
                new dev.voidcraft.model.block.BlockTypeId("minecraft", "grass_block"), true, .6f, .6f), false);
        int survey = switch (tag) {
            case "floor123" -> 19168;
            case "floor126" -> 19690;
            case "floor127" -> 18588;
            case "floor130" -> 16848;
            case "floor135" -> 18994;
            case "floor198" -> 18704;
            case "floor199" -> 18646;
            case "floor200" -> 18414;
            case "floor201" -> 19661;
            case "floor202" -> 18414;
            case "floor203" -> 19168;
            case "floor137" -> 19690;
            case "floor134" -> 18240;
            default -> 0;
        };
        if (pads && survey > 0) {
            // The exact mixed surface under the rotating wreck at the failed host step.
            try (var reader = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(Files.newInputStream(Path.of(tag + ".rows.gz")))))) {
                for (var row : reader.lines().toList()) {
                    var c = row.split(" ");
                    int x = Integer.parseInt(c[0]), y = Integer.parseInt(c[1]), z = Integer.parseInt(c[2]);
                    int width = Integer.parseInt(c[3]);
                    var price = new ContactMaterial.Resistance(Long.parseLong(c[4]), Double.parseDouble(c[5]));
                    for (int i = 0; i < width; i++)
                        cells.add(new ContactMaterial.Cell(1, x + i, y, z, c[6], price));
                }
            }
            if (cells.size() != count + survey) throw new AssertionError("wrong terrain");
        } else if (pads && tag.equals("rest")) {
            // Preserve the entire 598-cell wreck at exactly the same relative
            // height on a raised platform. A second height is visible outside.
            a.p.y++;
            for (int x = -half; x < half; x++)
                for (int z = low; z < high; z++) {
                    cells.add(Replay.recordedCell(1, x, -61, z, "Block{minecraft:grass_block}"));
                    if (z > 32) cells.add(Replay.recordedCell(1, x, -60, z, "Block{minecraft:packed_ice}"));
                }
        } else if (pads) {
            var ice = ContactMaterial.Resistance.sampled(new dev.voidcraft.domain.collision.CollisionMaterialPort.Sample(
                    new dev.voidcraft.model.block.BlockTypeId("minecraft", "packed_ice"), true, .5f, .5f), false);
            for (int z = 19; z < 147; z++) {
                for (int x = -64; x < 64; x++) {
                    cells.add(new ContactMaterial.Cell(1, x, -61, z, "Block{minecraft:grass_block}[snowy=false]", grass));
                    if (Math.abs(x) > 14) continue;
                    if (z >= 56 && z <= 112)
                        cells.add(new ContactMaterial.Cell(1, x, -60, z, "Block{minecraft:packed_ice}", ice));
                    if (z >= 62 && z <= 118)
                        cells.add(new ContactMaterial.Cell(1, x, -59, z, "Block{minecraft:packed_ice}", ice));
                }
            }
            if (cells.size() != count + 19690) throw new AssertionError("wrong launch pad coverage");
        } else for (int x = -half; x < half; x++)
            for (int z = low; z < high; z++)
                cells.add(tag.startsWith("floor")
                        ? new ContactMaterial.Cell(1, x, -61, z, "Block{minecraft:grass_block}[snowy=false]", grass)
                        : Replay.recordedCell(1, x, -61, z, "Block{minecraft:grass_block}"));
        if (blocked) cells.add(new ContactMaterial.Cell(1, -35, -60, 47, "Block{minecraft:grass_block}", grass));
        var m = new ContactSolver(cells, false);
        if (m.l.length != count) throw new AssertionError("wrong wreck");
        for (int i = 0; i < m.l.length; i++) {
            var q = m.l[i].q;
            var s = states.get(i);
            q.left = s[0];
            q.shift.set(triple(s, 1));
            q.size.set(triple(s, 4));
        }
        var zero = new Vector3d();
        var b = new Manifold.Body(zero, zero, new Quaterniond(), zero, zero, Double.POSITIVE_INFINITY,
                new Matrix3d());
        b.inverse.zero();
        if (history) {
            check(a.I.m00(), d[26], 1e-7);
            m.j.set(triple(d, 35));
            m.torqueA.set(triple(d, 38));
        }
        if (tag.equals("rest") && pads) {
            if (!Support.holds(m, a, -60, 10)) throw new AssertionError("lost measured support on raised pad");
            a.p.y += .001;
            if (Support.holds(m, a, -60, 10)) throw new AssertionError("unsupported air gap");
            a.p.y -= 1.001;
            if (Support.holds(m, a, -60, 10)) throw new AssertionError("held through solid ice");
            return a;
        }
        if (tag.equals("floor119") || survey > 0) {
            a.v.set(triple(d, 4));
            a.spin.set(triple(d, 7));
            var force = triple(d, 10).add(triple(d, 19)).add(0, -10 * a.mass, 0);
            var torque = triple(d, 13).fma(60 * a.I.m00(), triple(d, 22));
            if (tag.equals("floor202")) {
                var loads = WrenchTest.recorded(Files.readAllLines(Path.of(tag + ".loads.txt")),
                        "VCLOAD ADD 23580 35912 1 ");
                check(loads.force().distance(triple(d, 10)), 0, 1e-8);
                check(loads.torque(a.q).distance(triple(d, 13)), 0, 1e-8);
                var stop = Support.arrest(m, a, -60, force, torque, 1. / 60);
                if (stop == null) throw new AssertionError("detached ledge invalidated grass support");
                check(a.energy() + stop.externalWork() - stop.heat() - stop.integrationLoss() - stop.stored(), 0, 1e-6);
                check(new Vector3d(a.v).mul(a.mass).fma(1./60, force).add(stop.impulse()).length(), 0, 1e-6);
                check(a.I.transform(a.spin, new Vector3d()).fma(1./60, torque).add(stop.moment()).length(), 0, 1e-6);
                a.p.z += .02;
                if (m.localOverlaps(a, b) == 0 || Support.arrest(m, a, -60, force, torque, 1./60) != null)
                    throw new AssertionError("held through raised ice");
                return a;
            }
            if (tag.equals("floor135") || tag.equals("floor130")) {
                var stop = Support.arrest(m, a, -60, force, torque, 1. / 60);
                if (blocked) {
                    if (stop != null) throw new AssertionError("resting inside an obstruction");
                    return a;
                }
                if (stop == null) throw new AssertionError("remote ice pad prevented grass support");
                check(a.energy() + stop.externalWork() - stop.heat() - stop.integrationLoss() - stop.stored(), 0, 1e-6);
                check(new Vector3d(a.v).mul(a.mass).fma(1./60, force).add(stop.impulse()).length(), 0, 1e-6);
                check(a.I.transform(a.spin, new Vector3d()).fma(1./60, torque).add(stop.moment()).length(), 0, 1e-6);
                if (tag.equals("floor135")) return a;
            } else if (Support.arrest(m, a, -60, force, torque, 1. / 60) != null)
                throw new AssertionError("held an unbalanced wreck");
            if (survey > 0 && !tag.equals("floor123")) {
                var lines = Files.readAllLines(Path.of(tag + ".loads.txt"));
                var prefix = switch (tag) {
                    case "floor126" -> "VCLOAD ADD 6588 36440 1 ";
                    case "floor127" -> "VCLOAD ADD 22542 35930 1 ";
                    case "floor130" -> "VCLOAD ADD 22488 35432 1 ";
                    case "floor134" -> "VCLOAD ADD 16866 29162 1 ";
                    case "floor203" -> "VCLOAD ADD 17490 31454 1 ";
                    case "floor137" -> "VCLOAD ADD 17262 30674 1 ";
                    case "floor198" -> "VCLOAD ADD 16152 29600 1 ";
                    case "floor199" -> "VCLOAD ADD 16434 29906 1 ";
                    case "floor200" -> "VCLOAD ADD 16548 29942 1 ";
                    case "floor201" -> "VCLOAD ADD 16086 29546 1 ";
                    default -> throw new AssertionError("unknown load identity for " + tag);
                };
                int expected = switch (tag) {
                    case "floor127", "floor130", "floor134" -> 4;
                    default -> 6;
                };
                if (lines.size() != expected || lines.stream().anyMatch(row -> !row.startsWith(prefix))
                        || Long.parseLong(prefix.split(" ")[3]) != d[0])
                    throw new AssertionError("wrong force queue for " + tag);
                var loads = WrenchTest.recorded(lines, prefix);
                check(loads.force().distance(triple(d, 10)), 0, 1e-8);
                check(loads.torque(a.q).distance(triple(d, 13)), 0, 1e-8);
                m.u.drive = loads.predict(a.spin, a.q, 1./60, a.I.m00());
            }
            if (survey > 0 && !tag.equals("floor123") && (m.u.drive == null || !history))
                throw new AssertionError("missing measured loads or geometry history for " + tag);
            corner(m, a, b, d, false);
            return a;
        }
        if (tag.equals("berth") || tag.equals("keelrest")) {
            a.v.set(triple(d, 4));
            a.spin.set(triple(d, 7));
            var force = triple(d, 10).add(triple(d, 19)).add(0, -10 * a.mass, 0);
            var torque = triple(d, 13).fma(60 * a.I.m00(), triple(d, 22));
            double work = m.receipts();
            var stop = Support.arrest(m, a, -60, force, torque, 1. / 60);
            if (stop == null) throw new AssertionError("rejected distributed support");
            check(a.energy() + stop.externalWork(), stop.heat() + stop.stored() + stop.integrationLoss(), 1e-8);
            check(momentum(a).add(stop.impulse()).fma(1. / 60, force).length(), 0, 1e-6);
            check(a.I.transform(a.spin, new Vector3d()).add(stop.moment()).fma(1. / 60, torque).length(), 0, 1e-6);
            if (Support.carries(m, a, -60, new Vector3d(0, 1e10, 0), zero))
                throw new AssertionError("unlimited support");
            if (m.receipts() != work || stop.heat() < 0 || stop.stored() < 0)
                throw new AssertionError("unsupported energy");
            return a;
        }
        if (tag.equals("settle")) {
            // Drop 20. Replay the braking interval and the next actual host
            // sample. Geometry after 63 measured steps from pose 30986.
            double work = m.receipts();
            Support.Arrest prior = null;
            for (String row : Files.readAllLines(Path.of("settle.txt"))) {
                var state = Arrays.stream(row.split(" ")).mapToDouble(Double::parseDouble).toArray();
                a.p.set(triple(state, 1));
                a.q.set(state[30], state[31], state[32], state[33]);
                a.v.set(triple(state, 4));
                a.spin.set(triple(state, 7));
                var force = triple(state, 10).add(triple(state, 19)).add(0, -10 * a.mass, 0);
                var torque = triple(state, 13).fma(60 * a.I.m00(), triple(state, 22));
                var reaction = Support.arrest(m, a, -60, force, torque, 1. / 60, prior);
                if (reaction == null) throw new AssertionError("lost support at " + state[0]);
                double reserve = prior == null ? 0 : prior.stored();
                check(a.energy() + reaction.externalWork() + reserve,
                        reaction.heat() + reaction.integrationLoss() + reaction.stored(), 1e-8);
                if (!(reaction.heat() >= 0 && reaction.stored() >= 0)) throw new AssertionError("active support");
                if (prior != null) {
                    if (!(reaction.stored() < reserve)
                            || Support.arrest(m, a, -60, force, torque, 1. / 60) != null)
                        throw new AssertionError("unloading needs paid strain");
                }
                prior = reaction;
            }
            if (m.receipts() != work) throw new AssertionError("settling consumed material");
            return a;
        }
        if (tag.equals("brake")) {
            a.v.set(triple(d, 4));
            a.spin.set(triple(d, 7));
            var force = triple(d, 10).add(triple(d, 19)).add(0, -10 * a.mass, 0);
            var torque = triple(d, 13).fma(60 * a.I.m00(), triple(d, 22));
            // Measured on the following host step. All surviving contacts
            // lie behind the mass centre, so they cannot support the load.
            var observed = Arrays.stream(Files.readString(Path.of("parked.txt")).trim().split(" "))
                    .mapToDouble(Double::parseDouble).toArray();
            var after = new Manifold.Body(triple(observed, 1), triple(observed, 27),
                    new Quaterniond(observed[30], observed[31], observed[32], observed[33]),
                    zero, zero, observed[25], new Matrix3d().scale(observed[26]));
            if (Support.carries(m, after, -60, new Vector3d(force).negate(), new Vector3d(torque).negate()))
                throw new AssertionError("held a wreck on one side of the centre");
            double work = m.receipts();
            if (Support.arrest(m, a, -60, force, torque, 1. / 60) != null)
                throw new AssertionError("brake would roll off support");
            if (m.receipts() != work) throw new AssertionError("rejected brake consumed material");
            corner(m, a, b, d, tag.equals("bank"));
            return a;
        }
        if (!tag.equals("rest")) {
            corner(m, a, b, d, tag.equals("bank"));
            return a;
        }
        double work = m.receipts();
        var state = new BodyState(a);
        for (int i = 0; i < 60; i++) {
            double load = 10 * a.mass / 60;
            var result = m.holdAgainstGravity(a, b, 10, 1. / 60);
            if (result == null || result.spent() != 0) throw new AssertionError("unstable wreck");
            check(m.groundMomentum.distance(0, -load, 0), 0, 1e-6);
            check(m.groundMoment.distance(a.p.cross(m.groundMomentum, new Vector3d())), 0, 1e-6);
            if (work != m.receipts()) throw new AssertionError("static support changed material");
            check(a.p.distance(state.position()), 0, 1e-9);
            check(a.v.length() + a.spin.length(), 0, 1e-9);
        }
        // Resolve the actual endpoint wrench needed to stop this moving wreck.
        double dt = 1. / 60;
        var force = triple(d, 10).add(triple(d, 19)).add(0, -10 * a.mass, 0);
        var torque = triple(d, 13);
        a.v.set(triple(d, 4));
        a.spin.set(triple(d, 7));
        var arrest = a.v.mul(-a.mass / dt, new Vector3d()).sub(force);
        var moment = a.I.transform(a.spin, new Vector3d()).div(-dt).sub(torque);
        // The full stopping moment needs a resultant outside the measured
        // contact polygon. A smaller brake while gravity continues to act
        // is feasible. Check both before attempting an actual arrest.
        if (Support.carries(m, a, -60, arrest, moment))
            throw new AssertionError("ground cannot arrest the recorded motion in one step");
        var demand = arrest.lerp(new Vector3d(force).negate(), .75, new Vector3d());
        var reduced = moment.lerp(new Vector3d(torque).negate(), .75, new Vector3d());
        if (!Support.carries(m, a, -60, demand, reduced))
            throw new AssertionError("lost feasible braking load");
        if (Support.carries(m, a, -60, demand, new Vector3d(0, 1e10, 0))
                || Support.carries(m, a, -60, new Vector3d(1e9, demand.y, 0), reduced)
                || Support.carries(m, a, -60, new Vector3d(demand).negate(), reduced))
            throw new AssertionError("unlimited traction, yaw or tension");
        // An actual arrest must refuse the first demand, settle when the
        // load and travel fit the remaining elastic range, and stay still.
        if (Support.arrest(m, a, -60, force, torque, dt) != null)
            throw new AssertionError("clamped the measured roll");
        a.v.mul(.25);
        a.spin.mul(.25);
        var momentum = momentum(a);
        var angular = a.I.transform(a.spin, new Vector3d());
        double kinetic = a.energy();
        var stop = Support.arrest(m, a, -60, force, torque, dt);
        if (stop == null || !(stop.heat() > 0)) throw new AssertionError("failed to settle");
        check(momentum.add(stop.impulse()).fma(dt, force).length(), 0, .00001);
        check(angular.add(stop.moment()).fma(dt, torque).length(), 0, .00001);
        check(kinetic + stop.externalWork(), stop.heat() + stop.stored() + stop.integrationLoss(), .00001);
        if (m.receipts() != work) throw new AssertionError("arrest consumed deformation");
        a.v.zero();
        a.spin.zero();
        a.v.y = -1;
        reject(m, a, b);
        a.v.zero();
        a.spin.x = .001;
        reject(m, a, b);
        a.spin.zero();
        a.p.y += .001;
        reject(m, a, b);
        a.p.set(state.position());
        if (m.holdAgainstGravity(a, b, 1000000, 1. / 60) != null)
            throw new AssertionError("held a load beyond material capacity");
        // Keep the contact geometry fixed while moving the mass centre outside its support.
        var offset = new Vector3d(32, 0, 0);
        a.origin.add(offset);
        a.p.add(offset.rotate(a.q));
        reject(m, a, b);
        return a;
    }

    // Reconstruct drop6 input 31268 after 77 further removals on the ground.
    private static void corner(ContactSolver m, Manifold.Body a, Manifold.Body b, double[] d, boolean seam) {
        double dt = 1. / 60;
        b.p.set(0, -60, 80);
        b.origin.set(b.p);
        var spin = triple(d, 7);
        var change = a.inverse.transform(triple(d, 13)).mul(dt).add(triple(d, 22));
        var force = triple(d, 10);
        a.v.set(triple(d, 4)).fma(.525, new Vector3d(force).mul(dt / a.mass).add(0, -10 * dt, 0))
                .fma(.525 * dt / a.mass, triple(d, 19));
        a.spin.set(spin).fma(.525, change);
        if (m.u.drive == null) m.u.drive = new ContactSolver.Pose.Drive(spin, triple(d, 16), force.mul(dt / a.I.m00()), change);
        double energy = a.energy();
        double work = m.receipts();
        var p = momentum(a);
        var h = angular(a);
        var result = m.step(a, b, dt, 32);
        if (result == null || !(result.spent() > 0) || m.localOverlaps(a, b) != (seam ? 1 : 0))
            throw new AssertionError("rotating corner did not resolve");
        if (seam) {
            var plate = m.l[517];
            var tile = m.r[26067 - m.l.length];
            var residual = m.reloading.get(new ContactSolver.Pair(plate, tile, 0));
            if (residual == null || m.unresolved(a, b) != 0)
                throw new AssertionError("lost continuous floor withdrawal");
            check(residual, .00015108180323567, 1e-9);
            check(plate.q.left, 639775.9317195457, 0);
            m.reloading.clear();
            if (m.unresolved(a, b) != 1) throw new AssertionError("accepted without withdrawal proof");
        }
        check(energy - a.energy(), result.spent(), .01);
        check(m.receipts() - work, result.spent(), .01);
        check(p.sub(momentum(a)).distance(m.groundMomentum), 0, .001);
        check(h.sub(angular(a)).sub(b.p.cross(m.groundMomentum, new Vector3d()))
                .distance(m.groundMoment), 0, .01);
        System.out.println("rotating contact " + result);
    }

    // Independent midpoint quadrature, measured from the centre of the face.
    private static void quadrature(double rise, double other, double depth) {
        double load = 0, moment = 0;
        int n = 512;
        for (int i = 0; i < n; i++) {
            double x = (2. * i + 1) / n - 1;
            for (int j = 0; j < n; j++) {
                double y = (2. * j + 1) / n - 1;
                double pressure = Math.max(0, depth - .5 * (Math.abs(rise) - x * rise + other * (1 - y)));
                load += pressure;
                moment += x * pressure;
            }
        }
        check(ContactSolver.partialCentroid(rise, other, depth), moment / load, 2e-5);
    }

    private static void reject(ContactSolver solver, Manifold.Body a, Manifold.Body b) {
        if (solver.holdAgainstGravity(a, b, 10, 1. / 60) != null)
            throw new AssertionError("unsupported static reaction");
    }
}
