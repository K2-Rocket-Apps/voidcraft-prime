package dev.voidcraft.adapter.vs.contact;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** West50 approach. A coordinate threshold admitted the ship after contact at step 48212. */
final class RidgeEntry {
    public static void main(String[] args) throws IOException {
        try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(
                new FileInputStream("west50.txt.gz"))))) {
            double[][] frames = new double[15][];
            for (int i = 0; i < frames.length; i++)
                frames[i] = Arrays.stream(in.readLine().split(" ")).mapToDouble(Double::parseDouble).toArray();
            var stock = new ArrayList<ContactMaterial.Cell>();
            for (String line; (line = in.readLine()) != null; ) {
                var f = line.split(" ");
                if (f[3].startsWith("Block{minecraft:grass}") || f[3].startsWith("Block{minecraft:snow}[layers=1]"))
                    continue;
                int x = Integer.parseInt(f[0]);
                stock.add(ReplayMaterials.recorded(x < -100000 ? 0 : 1, x,
                        Integer.parseInt(f[1]), Integer.parseInt(f[2]), f[3]));
            }
            var c = ContactSolver.terrain(stock, true);
            if (c.l.length != 2436) throw new AssertionError();
            var b = new Manifold.Body(new Vector3d(), new Vector3d(), new Quaterniond(),
                    new Vector3d(), new Vector3d(), Double.POSITIVE_INFINITY, new Matrix3d());
            boolean owned = false;
            for (var r : frames) {
                var a = new Manifold.Body(new Vector3d(r[1], r[2], r[3]),
                        new Vector3d(-28669951.53865023, 132.29149920167535, 12290050.193016082),
                        new Quaterniond(r[10], r[11], r[12], r[13]), new Vector3d(r[4], r[5], r[6]),
                        new Vector3d(r[7], r[8], r[9]), 7265200, new Matrix3d());
                double travel = (a.v.length() + 40 * a.spin.length() + 10) / 60;
                double gap = Envelope.approach(c, a, b, travel);
                if (Envelope.approach(c, a, b, Double.NaN) > 0
                        || Envelope.approach(c, a, b, 7) > 0) throw new AssertionError();
                System.out.println("west " + r[0] + " " + gap);
                if (gap <= 0) {
                    if (!owned) throw new AssertionError("late admission " + r[0]);
                    compare(stock, c, a);
                    return;
                }
                if (!owned && gap <= travel) {
                    if (r[0] == 48128 || !(Envelope.clearance(c, a, b) > 0))
                        throw new AssertionError("premature or intersected");
                    owned = true;
                }
            }
            throw new AssertionError("control never touched");
        }
    }

    private static void compare(List<ContactMaterial.Cell> stock, ContactSolver lazy, Manifold.Body observed) {
        var eager = new ContactSolver(stock);
        var pose = new Manifold.Body[2];
        StepResult previous = null;
        for (int i = 0; i < 2; i++) {
            var solver = i == 0 ? eager : lazy;
            var a = pose[i] = new Manifold.Body(observed.p, observed.origin, observed.q, observed.v,
                    observed.spin, observed.mass, new Matrix3d().scaling(8.315208029305035e8));
            var ground = new Manifold.Body(new Vector3d(), new Vector3d(), new Quaterniond(),
                    new Vector3d(), new Vector3d(), Double.POSITIVE_INFINITY, new Matrix3d());
            ground.inverse.zero();
            var step = solver.step(a, ground, 1./60, 32);
            if (step == null || step.spent() <= 0) throw new AssertionError("missing first load");
            if (i == 1 && (!step.equals(previous) || !pose[0].p.equals(a.p) || !pose[0].q.equals(a.q)
                    || !pose[0].v.equals(a.v) || !pose[0].spin.equals(a.spin)))
                throw new AssertionError("different contact response");
            previous = step;
        }
        for (int i = 0; i < eager.receiptCount(); i++)
            if (eager.failure(i) != lazy.failure(i)) throw new AssertionError("changed failure order");
    }
}
