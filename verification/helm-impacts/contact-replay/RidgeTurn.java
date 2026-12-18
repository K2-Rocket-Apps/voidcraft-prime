package dev.voidcraft.verification.contact;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.Vector3d;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import static dev.voidcraft.verification.contact.Replay.triple;
import static dev.voidcraft.verification.contact.Manifold.Body;

/** Last loaded input from auto58 and reconstructed partially crushed neighborhood. */
final class RidgeTurn {
    public static void main(String[] args) throws Exception {
        Replay.check(solve(32), solve(48), .001);
    }

    private static double solve(int budget) throws IOException {
        var cells = new ArrayList<ReplayMaterials.Cell>();
        var shape = new ArrayList<double[]>();
        String[] r;
        try (var in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream("ridge-turn.txt.gz"))))) {
            r = in.readLine().split(" ");
            for (String line; (line = in.readLine()) != null; ) {
                String[] row = line.split(" ");
                var quote = new ReplayMaterials.Resistance(Long.parseLong(row[5]), Double.parseDouble(row[6]));
                cells.add(new ReplayMaterials.Cell(Integer.parseInt(row[0]), Integer.parseInt(row[1]),
                        Integer.parseInt(row[2]), Integer.parseInt(row[3]), row[4], quote));
                shape.add(Arrays.stream(row, 7, row.length).mapToDouble(Double::parseDouble).toArray());
            }
        }
        var c = new ContactSolver(cells);
        int n = 0;
        for (var group : new Manifold.Node[][]{c.grid.left, c.grid.right}) {
            for (var node : group) {
                var s = shape.get(n++);
                node.left = s[0];
                node.size.set(triple(s, 1));
                node.shift.set(triple(s, 4));
            }
        }
        var d = Arrays.stream(r, 1, r.length).mapToDouble(Double::parseDouble).toArray();
        var a = new Body(triple(d, 1), triple(d, 27), new Quaterniond(d[30], d[31], d[32], d[33]),
                triple(d, 4), triple(d, 7), d[25], new Matrix3d().scaling(d[26]));
        var centre = new Vector3d(-2172, 132, -2622);
        var b = new Body(centre, centre, new Quaterniond(), new Vector3d(), new Vector3d(),
                Double.POSITIVE_INFINITY, new Matrix3d());
        b.inverse.zero();
        double dt = 1.0 / 60;
        var dv = triple(d, 10).mul(dt / a.mass).add(0, -10 * dt, 0);
        var ang = a.inverse.transform(triple(d, 13)).mul(dt).add(triple(d, 22));
        a.v.fma(.525, dv).fma(.525 * dt / a.mass, triple(d, 19));
        a.spin.fma(.525, ang);
        c.u.drive = new ContactSolver.Pose.Drive(triple(d, 7), triple(d, 16),
                triple(d, 10).mul(dt / a.I.m00()), ang);
        int overlap = c.localOverlaps(a, b);
        if (overlap != 136 || c.l.length != 2436) throw new AssertionError("geometry " + overlap);
        double before = a.energy();
        double mass = Ridge.inventory(c);
        double paid = c.receipts();
        var linear = Replay.momentum(a);
        var angular = Replay.angular(a);
        var out = c.step(a, b, dt, budget);
        if (out == null || !(out.spent() > 0)) throw new AssertionError("rejected terrain turn " + d[0]);
        Replay.check(before - a.energy(), out.spent(), .01);
        Replay.check(mass - Ridge.inventory(c), c.sweptMass, .00001);
        Replay.check(c.receipts() - paid + c.inelastic + c.debrisEnergy, out.spent(), .01);
        linear.sub(c.rockMomentum).sub(c.groundMomentum);
        angular.sub(centre.cross(c.rockMomentum, new Vector3d())).sub(c.rockMoment);
        angular.sub(centre.cross(c.groundMomentum, new Vector3d())).sub(c.groundMoment);
        Replay.check(linear.distance(Replay.momentum(a)), 0, .001);
        Replay.check(angular.distance(Replay.angular(a)), 0, .01);
        System.out.println("ridge turn " + out);
        return out.spent();
    }
}
