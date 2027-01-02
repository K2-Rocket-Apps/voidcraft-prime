package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** The hot inner product must match the dense reference bit for bit, including accumulation order. */
class PushShapeTest {

    @Test
    void anUnloadedPatchKeepsTheLimitingArmOfAnInitiallyClosingFace() {
        var solve = new PushSolve(new Mover[0]);
        var patches = new Patches(null, solve);
        var patch = new Patches.Patch();
        patch.closing = 2;
        patch.enters = 0.125;
        patch.mean = 0.4;
        solve.normal[0] = 1;
        solve.most[0] = 5;
        double[] holder = new double[6];
        double[] owner = new double[6];
        // An arbitrarily small impulse acts at first contact. With twice the original
        // closing speed removed by other patches, half its effect acts at the midpoint.
        assertEquals(0.125, patches.when(patch, holder, owner, 0.5), 1e-12);
        owner[0] = 4;
        assertEquals(0.3125, patches.when(patch, holder, owner, 0.5), 1e-12);
        patch.closing = 0;
        assertEquals(0.5, patches.when(patch, holder, owner, 0.5), 1e-12);
    }

    @Test
    void sparseLeversGiveTheSameLowerTriangleAsTheDenseProduct() {
        Random random = new Random(99221);
        double[] dense = new double[18 * 18];
        double[] sparse = new double[dense.length];
        for (int patch = 0; patch < 2048; patch++) {
            double[] a = lever(random, 1);
            double[] b = lever(random, -1);
            double[] t = random.doubles(9, -100, 100).toArray();
            check(dense, sparse, 6, a, 6, a, t);
            check(dense, sparse, 12, b, 12, b, t);
            if (patch % 2 == 0) {
                check(dense, sparse, 12, b, 6, a, t);
            } else {
                check(dense, sparse, 12, a, 0, b, t);
            }
        }
    }

    private static double[] lever(Random random, double s) {
        double x = random.nextDouble() - 0.5;
        double y = random.nextDouble() - 0.5;
        double z = random.nextDouble() - 0.5;
        return new double[] {s, 0, 0, 0, z, -y, 0, s, 0, -z, 0, x, 0, 0, s, y, -x, 0};
    }

    private static void check(double[] dense, double[] sparse, int r, double[] a, int c, double[] b, double[] t) {
        for (int i = 0; i < 6; i++) {
            double x = a[i] * t[0] + a[6 + i] * t[3] + a[12 + i] * t[6];
            double y = a[i] * t[1] + a[6 + i] * t[4] + a[12 + i] * t[7];
            double z = a[i] * t[2] + a[6 + i] * t[5] + a[12 + i] * t[8];
            for (int j = 0; j < 6 && c + j <= r + i; j++) {
                dense[(r + i) * 18 + c + j] += x * b[j] + y * b[6 + j] + z * b[12 + j];
            }
        }
        PushSolve.shape(sparse, 18, r, a, c, b, t);
        assertArrayEquals(dense, sparse);
    }
}
