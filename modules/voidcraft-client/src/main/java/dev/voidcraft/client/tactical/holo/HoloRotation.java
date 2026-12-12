package dev.voidcraft.client.tactical.holo;

/**
 * The Tactical holo console's rotations (ADR-0135 Amendment 3): a 3 by 3 matrix as nine numbers, row by row, turning a
 * ship's own axes into the world's.
 *
 * <p>Two boundaries cross here and nowhere else: a ship-to-world render transform becomes a rotation by
 * {@link #rowMajor} from its upper 3 by 3, and the world is carried back into the ship's own axes by
 * {@link #applyInverse}, which for a rotation is its transpose. Tested against JOML's own {@code transformDirection}.
 */
public final class HoloRotation {

    /** No turn at all. */
    public static final double[] IDENTITY = {1, 0, 0, 0, 1, 0, 0, 0, 1};

    private HoloRotation() {
    }

    /**
     * A turn by yaw about Y, then pitch about X, then roll about Z.
     *
     * @return the rotation, row by row
     */
    public static double[] of(double yaw, double pitch, double roll) {
        double cy = Math.cos(yaw);
        double sy = Math.sin(yaw);
        double cp = Math.cos(pitch);
        double sp = Math.sin(pitch);
        double cr = Math.cos(roll);
        double sr = Math.sin(roll);
        return new double[] {
            cy * cr + sy * sp * sr, -cy * sr + sy * sp * cr, sy * cp,
            cp * sr, cp * cr, -sp,
            -sy * cr + cy * sp * sr, sy * sr + cy * sp * cr, cy * cp};
    }

    /**
     * The rotation of a JOML matrix's upper 3 by 3, named as JOML names its elements: {@code mCR} is column C, row R.
     *
     * @return the rotation, row by row
     */
    public static double[] rowMajor(double m00, double m10, double m20, double m01, double m11, double m21, double m02,
            double m12, double m22) {
        return new double[] {m00, m10, m20, m01, m11, m21, m02, m12, m22};
    }

    /** Ship to world: the rotation applied to a vector. */
    public static void apply(double[] m, double x, double y, double z, double[] out) {
        out[0] = m[0] * x + m[1] * y + m[2] * z;
        out[1] = m[3] * x + m[4] * y + m[5] * z;
        out[2] = m[6] * x + m[7] * y + m[8] * z;
    }

    /** World to ship: the rotation's inverse, its transpose, applied to a vector. */
    public static void applyInverse(double[] m, double x, double y, double z, double[] out) {
        out[0] = m[0] * x + m[3] * y + m[6] * z;
        out[1] = m[1] * x + m[4] * y + m[7] * z;
        out[2] = m[2] * x + m[5] * y + m[8] * z;
    }
}
