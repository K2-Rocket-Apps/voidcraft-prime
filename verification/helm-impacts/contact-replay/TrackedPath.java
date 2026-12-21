package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.WrenchTest.vec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Follow the same model point through a native origin change, including free intervals. */
final class TrackedPath {
    private static double[] read(List<String> lines, String event, int step) {
        var key = "VCERODE " + event + " " + step + " ";
        return Arrays.stream(lines.stream().filter(s -> s.startsWith(key)).findFirst().orElseThrow()
                .substring(key.length()).split(" ")).mapToDouble(Double::parseDouble).toArray();
    }

    private static Quaterniond rotation(double[] values, int i) {
        return new Quaterniond(values[i], values[i+1], values[i+2], values[i+3]);
    }

    // Recreate the recorded crash up to the last successful callback.
    // Every prior impulse and failure count must match the historical path
    // before changing how the last interval predicts the swept geometry.
    private static ContactSolver survey() throws Exception {
        var cells = new java.util.ArrayList<ContactMaterial.Cell>();
        try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("keel138.real.frame.gz")))))) {
            for (var line : reader.lines().skip(3).toList()) {
                var v = line.split(" ");
                cells.add(new ContactMaterial.Cell(Integer.parseInt(v[0]), Integer.parseInt(v[1]),
                        Integer.parseInt(v[2]), Integer.parseInt(v[3]), v[4],
                        new ContactMaterial.Resistance(Long.parseLong(v[12]), Double.parseDouble(v[13]))));
            }
        }
        if (cells.size() != 4872) throw new AssertionError("missing original hull");
        return new ContactSolver(cells);
    }

    static void check() throws Exception {
        var lines = Files.readAllLines(Path.of("keel138-path.txt"));
        double peak = 0;
        var solver = survey();
        for (int k = 26708; k < 26810; k += 6) {
            var active = read(lines, "ACTIVE", k);
            var host = read(lines, "HOST", k);
            var in = read(lines, "INPUT", k);
            var end = read(lines, "INPUT", k+6);
            var next = read(lines, "ACTIVE", k+6);
            var step = read(lines, "STEP", k);
            var bodies = new Manifold.Body[2];
            for (int side = 0; side < 2; side++) {
                int i = 3*side, q = 18+4*side;
                var a = new Manifold.Body(vec(active, 2+i), vec(in, i), rotation(in,q),
                        vec(in,6+i), vec(in,12+i), active[side], new Matrix3d().scaling(in[26+side]));
                var pose = new ContactSolver.Pose();
                var forces = WrenchTest.recorded(lines,"VCLOAD ADD "+(k-13586)+" "+k+" "+(1+side)+" ");
                pose.drive = forces.predict(vec(active,14+i), a.q, 1./60, host[6+side]);
                var frame = new ShedMass.Frame(a, new Vector3d(a.origin).sub(vec(host,i)), vec(read(lines,"REBASE",k),i));
                pose.track(frame);
                bodies[side] = a;
                var trial = side == 0 ? solver.u : solver.v;
                trial.drive = pose.drive;
                if (k == 26804) trial.track(frame);
                var sign = side == 0 ? -1 : 1;
                var moment = vec(read(lines,"SPIN",k),i).sub(a.spin).mul(sign * a.I.m00());
                pose.set(a, 1./60, vec(step,22), moment, sign);
                var measured = rotation(end,q);
                Replay.check(pose.rot.difference(measured, new Quaterniond()).angle(), 0, 1e-7);
                var center = vec(next,2+i).sub(vec(end,i).sub(a.origin).rotate(measured));
                peak = Math.max(peak, pose.p.distance(center));
            }
            var energy = bodies[0].energy() + bodies[1].energy();
            var impulse = Replay.momentum(bodies[0]).add(Replay.momentum(bodies[1]));
            var spin = Replay.angular(bodies[0]).add(Replay.angular(bodies[1]));
            var out = solver.step(bodies[0], bodies[1], 1./60, 32);
            if (out == null) throw new AssertionError("failed strike at "+k);
            Replay.check(energy - bodies[0].energy() - bodies[1].energy(), out.spent(), .01);
            Replay.check(out.spent(), out.materialWork(), .01);
            Replay.check(impulse.sub(Replay.momentum(bodies[0])).sub(Replay.momentum(bodies[1])).length(), 0, .001);
            // Transport to the mapped origin changes orbital angular momentum
            // by delta-r cross p. Account for this independently of contact torque.
            for (int i = 0; i < 2; i++) {
                var shift = i == 0 ? solver.u.displacement : solver.v.displacement;
                spin.add(shift.cross(Replay.momentum(bodies[i]), new Vector3d())).sub(Replay.angular(bodies[i]));
            }
            Replay.check(spin.length(), 0, .01);
            if (k < 26804) {
                Replay.check(out.spent(),step[1],.01);
                Replay.check(solver.j.distance(vec(step,22)),0,.001);
                if (solver.failureCount != step[2]) throw new AssertionError("wrong collapse at "+k);
            } else {
                if (solver.localOverlaps(bodies[0], bodies[1]) != 0 || out.spent() <= 0)
                    throw new AssertionError("failed last interval");

            }
        }
        if (!(peak < 1e-7)) throw new AssertionError("surviving hull endpoint missed by "+peak+" m");
    }
}
