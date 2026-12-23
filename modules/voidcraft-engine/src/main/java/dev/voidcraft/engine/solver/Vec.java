package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.Rotation;

/** Sums with plain numbers, for what is worked out many times a step. A matrix is nine numbers, row by row. */
final class Vec {

    private Vec() {
    }

    /** The matrix that turns a body's axes into the region's. */
    static void matrix(Rotation q, double[] r) {
        double x = q.x();
        double y = q.y();
        double z = q.z();
        double w = q.w();
        r[0] = 1.0 - 2.0 * (y * y + z * z);
        r[1] = 2.0 * (x * y - w * z);
        r[2] = 2.0 * (x * z + w * y);
        r[3] = 2.0 * (x * y + w * z);
        r[4] = 1.0 - 2.0 * (x * x + z * z);
        r[5] = 2.0 * (y * z - w * x);
        r[6] = 2.0 * (x * z - w * y);
        r[7] = 2.0 * (y * z + w * x);
        r[8] = 1.0 - 2.0 * (x * x + y * y);
    }

    /** The turn a after the turn b. */
    static Rotation times(Rotation a, Rotation b) {
        return Rotation.normalized(a.w() * b.x() + a.x() * b.w() + a.y() * b.z() - a.z() * b.y(),
                a.w() * b.y() - a.x() * b.z() + a.y() * b.w() + a.z() * b.x(),
                a.w() * b.z() + a.x() * b.y() - a.y() * b.x() + a.z() * b.w(),
                a.w() * b.w() - a.x() * b.x() - a.y() * b.y() - a.z() * b.z());
    }

    /** transposed(a) x b. */
    static void transposedTimes(double[] a, double[] b, double[] out) {
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                out[3 * row + column] = a[row] * b[column] + a[3 + row] * b[3 + column] + a[6 + row] * b[6 + column];
            }
        }
    }

    /** r x m x transposed(r), for a symmetric m. */
    static double[] turned(double[] r, double[] m) {
        double[] half = new double[9];
        double[] out = new double[9];
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                half[3 * row + column] = r[3 * row] * m[column] + r[3 * row + 1] * m[3 + column]
                        + r[3 * row + 2] * m[6 + column];
            }
        }
        for (int row = 0; row < 3; row++) {
            for (int column = row; column < 3; column++) {
                out[3 * row + column] = half[3 * row] * r[3 * column] + half[3 * row + 1] * r[3 * column + 1]
                        + half[3 * row + 2] * r[3 * column + 2];
                out[3 * column + row] = out[3 * row + column];
            }
        }
        return out;
    }

    static double[] numbers(InertiaTensor t) {
        return new double[] {t.ixx(), t.ixy(), t.ixz(), t.iyx(), t.iyy(), t.iyz(), t.izx(), t.izy(), t.izz()};
    }

    /** The inertia of a body about the region's axes. */
    static double[] inertia(double[] r, BodyMass mass) {
        return turned(r, numbers(mass.inertia()));
    }

    static double[] inverse(double[] m) {
        double a = m[4] * m[8] - m[5] * m[7];
        double b = m[5] * m[6] - m[3] * m[8];
        double c = m[3] * m[7] - m[4] * m[6];
        double d = 1.0 / (m[0] * a + m[1] * b + m[2] * c);
        return new double[] {a * d, (m[2] * m[7] - m[1] * m[8]) * d, (m[1] * m[5] - m[2] * m[4]) * d,
            b * d, (m[0] * m[8] - m[2] * m[6]) * d, (m[2] * m[3] - m[0] * m[5]) * d,
            c * d, (m[1] * m[6] - m[0] * m[7]) * d, (m[0] * m[4] - m[1] * m[3]) * d};
    }
}
