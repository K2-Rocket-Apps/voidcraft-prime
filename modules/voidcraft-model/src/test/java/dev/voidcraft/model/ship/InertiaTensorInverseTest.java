package dev.voidcraft.model.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelVector;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link InertiaTensor#inverseTimes}: the one adjugate inverse the fake's wrench integration and the
 * tractor beam's effective mass both use (ADR-0072). A transposition error here would show as a
 * torque that spins a hull about the wrong axis and a tractor gain computed for the wrong lever.
 */
class InertiaTensorInverseTest {

    private static final double TOLERANCE = 1e-9;

    @Test
    @DisplayName("a diagonal tensor inverts axis by axis")
    void diagonalInvertsAxisByAxis() {
        InertiaTensor tensor = new InertiaTensor(2, 0, 0, 0, 4, 0, 0, 0, 8);
        ModelVector out = tensor.inverseTimes(new ModelVector(2, 4, 8));
        assertEquals(1.0, out.x(), TOLERANCE);
        assertEquals(1.0, out.y(), TOLERANCE);
        assertEquals(1.0, out.z(), TOLERANCE);
    }

    @Test
    @DisplayName("a known full tensor matches its hand-computed inverse")
    void knownFullTensorMatchesItsInverse() {
        // [[4,1,0],[1,3,1],[0,1,2]] has determinant 18 and adjugate
        // [[5,-2,1],[-2,8,-4],[1,-4,11]], so I⁻¹·(1,0,0) is (5,-2,1)/18.
        InertiaTensor tensor = new InertiaTensor(4, 1, 0, 1, 3, 1, 0, 1, 2);
        assertEquals(18.0, tensor.determinant(), TOLERANCE);
        ModelVector out = tensor.inverseTimes(new ModelVector(1, 0, 0));
        assertEquals(5.0 / 18.0, out.x(), TOLERANCE);
        assertEquals(-2.0 / 18.0, out.y(), TOLERANCE);
        assertEquals(1.0 / 18.0, out.z(), TOLERANCE);
    }

    @Test
    @DisplayName("I·(I⁻¹·v) = v and I⁻¹·(I·v) = v for random symmetric positive tensors")
    void inverseRoundTripsBothWays() {
        Random random = new Random(72L);
        for (int trial = 0; trial < 200; trial++) {
            // Aᵀ·A plus a diagonal is symmetric positive definite, as a real inertia tensor is.
            double[][] a = new double[3][3];
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    a[i][j] = random.nextDouble() * 10.0 - 5.0;
                }
            }
            double[][] m = new double[3][3];
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    double sum = 0.0;
                    for (int k = 0; k < 3; k++) {
                        sum += a[k][i] * a[k][j];
                    }
                    m[i][j] = sum + (i == j ? 1.0 : 0.0);
                }
            }
            InertiaTensor tensor = InertiaTensor.rowMajor(
                    m[0][0], m[0][1], m[0][2], m[1][0], m[1][1], m[1][2], m[2][0], m[2][1], m[2][2]);
            ModelVector v = new ModelVector(random.nextDouble() * 100 - 50, random.nextDouble() * 100 - 50,
                    random.nextDouble() * 100 - 50);
            assertClose(v, tensor.times(tensor.inverseTimes(v)), 1e-6);
            assertClose(v, tensor.inverseTimes(tensor.times(v)), 1e-6);
        }
    }

    @Test
    @DisplayName("a rotated diagonal tensor inverts to the same rotation of the inverse diagonal")
    void rotatedTensorInvertsAsItsRotation() {
        // R·diag(1, 2, 5)·Rᵀ for a 30-degree turn about +Z; its inverse is R·diag(1, 1/2, 1/5)·Rᵀ.
        double c = Math.cos(Math.toRadians(30));
        double s = Math.sin(Math.toRadians(30));
        double[][] r = {{c, -s, 0}, {s, c, 0}, {0, 0, 1}};
        double[] diag = {1, 2, 5};
        double[][] tensor = new double[3][3];
        double[][] inverse = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                for (int k = 0; k < 3; k++) {
                    tensor[i][j] += r[i][k] * diag[k] * r[j][k];
                    inverse[i][j] += r[i][k] * (1.0 / diag[k]) * r[j][k];
                }
            }
        }
        InertiaTensor rotated = InertiaTensor.rowMajor(tensor[0][0], tensor[0][1], tensor[0][2],
                tensor[1][0], tensor[1][1], tensor[1][2], tensor[2][0], tensor[2][1], tensor[2][2]);
        ModelVector v = new ModelVector(3, -7, 11);
        ModelVector expected = new ModelVector(
                inverse[0][0] * 3 + inverse[0][1] * -7 + inverse[0][2] * 11,
                inverse[1][0] * 3 + inverse[1][1] * -7 + inverse[1][2] * 11,
                inverse[2][0] * 3 + inverse[2][1] * -7 + inverse[2][2] * 11);
        assertClose(expected, rotated.inverseTimes(v), 1e-9);
    }

    @Test
    @DisplayName("a singular tensor is refused, not inverted into infinities")
    void singularTensorIsRefused() {
        InertiaTensor flat = new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 0);
        assertFalse(flat.invertible());
        assertThrows(IllegalStateException.class, () -> flat.inverseTimes(new ModelVector(1, 1, 1)));
    }

    @Test
    @DisplayName("invertibility is judged relative to the tensor's scale, drone to capital ship")
    void invertibilityIsScaleRelative() {
        InertiaTensor drone = new InertiaTensor(1e-3, 0, 0, 0, 1e-3, 0, 0, 0, 1e-3);
        InertiaTensor capital = new InertiaTensor(1e12, 0, 0, 0, 1e12, 0, 0, 0, 1e12);
        assertTrue(drone.invertible());
        assertTrue(capital.invertible());
        assertEquals(1000.0, drone.inverseTimes(new ModelVector(1, 0, 0)).x(), 1e-6);
        assertEquals(1e-12, capital.inverseTimes(new ModelVector(1, 0, 0)).x(), 1e-24);
    }

    private static void assertClose(ModelVector expected, ModelVector actual, double tolerance) {
        double scale = Math.max(1.0, expected.length());
        assertEquals(expected.x(), actual.x(), tolerance * scale, () -> expected + " vs " + actual);
        assertEquals(expected.y(), actual.y(), tolerance * scale, () -> expected + " vs " + actual);
        assertEquals(expected.z(), actual.z(), tolerance * scale, () -> expected + " vs " + actual);
    }
}
