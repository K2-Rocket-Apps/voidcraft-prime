package dev.voidcraft.verification.contact;

import java.util.List;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

final class Compliance {
    private static Manifold.Body body(double mass) {
        return new Manifold.Body(new Vector3d(), new Vector3d(), new Quaterniond(),
                new Vector3d(), new Vector3d(), mass, new Matrix3d().scaling(700, 900, 1400));
    }

    private static void compare(boolean ground) {
        var solver = new ContactSolver(List.of(new ReplayMaterials.Cell(1, 10, 0, 0, "Block{minecraft:stone}")));
        var a = body(100);
        var b = body(ground ? Double.POSITIVE_INFINITY : 57);
        if (ground) b.inverse.zero();
        solver.beginLoads(a, b);
        var expected = new double[9][9];
        for (int i = 0; i < 9; i++) solver.matrix[i][i] = expected[i][i] = 1;
        // Compare all nine rows, including the foundation torque used for momentum accounting.
        for (int step = 1; step <= 200; step++) {
            double scale = 100 + step;
            var d = new Vector3d(1, step % 4, step % 7).normalize();
            var x = new Vector3d(step % 13, -3, 4).cross(d);
            var y = new Vector3d(-5, step % 31, 12).cross(d);
            solver.updateCompliance(scale, d, x, y);
            var l = new double[9];
            var r = new double[9];
            for (int i = 0; i < 3; i++) {
                l[i] = d.get(i);
                l[i + 3] = x.get(i) / 15;
                l[i + 6] = y.get(i) / 15;
                r[i] = (1 / a.mass + 1 / b.mass) * d.get(i);
                r[i + 3] = a.inverse.transform(x, new Vector3d()).get(i) * 15;
                r[i + 6] = b.inverse.transform(y, new Vector3d()).get(i) * 15;
            }
            var u = new double[9];
            var v = new double[9];
            for (int i = 0; i < 9; i++)
                for (int k = 0; k < 9; k++) {
                    u[i] += expected[i][k] * l[k];
                    v[k] += r[i] * expected[i][k];
                }
            double f = 1 / scale;
            for (int i = 0; i < 9; i++) f += r[i] * u[i];
            for (int i = 0; i < 9; i++) {
                for (int k = 0; k < 9; k++) expected[i][k] -= u[i] * v[k] / f;
            }
            // Compare the actual search direction against the independent
            // rank-one inverse after every additional contact. Exercise all
            // columns, including those with no response on fixed ground.
            for (int k = 0; k < 9; k++) {
                var result = new double[9];
                result[k] = 1;
                if (!solver.direct(result)) throw new AssertionError("singular load system");
                for (int i = 0; i < 9; i++) Replay.check(result[i], expected[i][k], 1e-9);
            }
        }
        solver.matrix[0] = solver.matrix[1].clone();
        if (solver.direct(new double[9])) throw new AssertionError("accepted singular response");
        if (solver.columnsInLoad != (ground ? 6 : 9)) throw new AssertionError("inactive ground columns");
    }

    public static void main(String[] args) {
        compare(false);
        compare(true);
    }
}
