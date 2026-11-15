package dev.voidcraft.model.space;

/**
 * A ship's orientation: the unit quaternion that rotates {@link CoordinateSpace#MODEL} axes onto
 * {@link CoordinateSpace#WORLD} axes.
 *
 * <p>There is exactly one rotation in the Ship API and it points one way, so the two conversions
 * are named {@link #rotate(ModelVector)} and {@link #unrotate(WorldVector)} rather than left to a
 * caller to compose. A general-purpose quaternion algebra is deliberately absent. Issue #39's
 * planet/chart conversion owns its composition inside that named boundary, with proper-basis and
 * round-trip tests; general gameplay callers still use the named conversions here.
 *
 * @param x the imaginary x component
 * @param y the imaginary y component
 * @param z the imaginary z component
 * @param w the real component
 */
public record Rotation(double x, double y, double z, double w) {

    /** How far a quaternion's norm may sit from one before it is refused. */
    private static final double UNIT_TOLERANCE = 1.0e-9;

    /** The identity orientation: model axes and world axes coincide. */
    public static final Rotation IDENTITY = new Rotation(0, 0, 0, 1);

    public Rotation {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Double.isFinite(w)) {
            throw new IllegalArgumentException("rotation components must be finite");
        }
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        if (Math.abs(norm - 1.0) > UNIT_TOLERANCE) {
            throw new IllegalArgumentException(
                    "rotation must be a unit quaternion, norm was " + norm
                            + "; use Rotation.normalized to normalise deliberately");
        }
    }

    /**
     * Normalise an arbitrary non-zero quaternion.
     *
     * <p>Separate from the constructor on purpose. An adapter reading a backend's quaternion has a
     * reason to normalise; gameplay code building one by hand almost always has a bug, and the
     * constructor should say so instead of quietly repairing it.
     *
     * @param x the imaginary x component
     * @param y the imaginary y component
     * @param z the imaginary z component
     * @param w the real component
     * @return the normalised rotation
     */
    public static Rotation normalized(double x, double y, double z, double w) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Double.isFinite(w)) {
            throw new IllegalArgumentException("rotation components must be finite");
        }
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        if (norm == 0.0) {
            throw new IllegalArgumentException("cannot normalise a zero quaternion");
        }
        return new Rotation(x / norm, y / norm, z / norm, w / norm);
    }

    /**
     * Build a rotation from an axis and an angle.
     *
     * @param axisX the axis x component; the axis need not be normalised
     * @param axisY the axis y component
     * @param axisZ the axis z component
     * @param radians the right-handed rotation angle about that axis
     * @return the rotation
     */
    public static Rotation ofAxisAngle(double axisX, double axisY, double axisZ, double radians) {
        Coordinates.requireFinite(axisX, axisY, axisZ);
        if (!Double.isFinite(radians)) {
            throw new IllegalArgumentException("rotation angle must be finite");
        }
        double axisLength = Coordinates.length(axisX, axisY, axisZ);
        if (axisLength == 0.0) {
            throw new IllegalArgumentException(
                    "rotation axis must not be zero length, got (" + axisX + ", " + axisY + ", " + axisZ + ")");
        }
        // An axis whose components are finite can still square to infinity. Without this the
        // division below silently produces a zero imaginary part and the method returns the
        // identity — a wrong answer where every other bad input in this API throws.
        if (!Double.isFinite(axisLength)) {
            throw new IllegalArgumentException(
                    "rotation axis length overflowed to " + axisLength + " for ("
                            + axisX + ", " + axisY + ", " + axisZ + ")");
        }
        double half = radians / 2.0;
        double s = Math.sin(half) / axisLength;
        return Rotation.normalized(axisX * s, axisY * s, axisZ * s, Math.cos(half));
    }

    /**
     * Rotate a free vector from model axes onto world axes.
     *
     * <p>A free vector carries no position, so no translation and no ship scale is applied. This is
     * the conversion a force, a torque, a velocity, or a unit direction uses.
     *
     * @param vector the model-space vector
     * @return the same quantity expressed on world axes
     */
    public WorldVector rotate(ModelVector vector) {
        double cx = y * vector.z() - z * vector.y();
        double cy = z * vector.x() - x * vector.z();
        double cz = x * vector.y() - y * vector.x();
        double ccx = y * cz - z * cy;
        double ccy = z * cx - x * cz;
        double ccz = x * cy - y * cx;
        return new WorldVector(
                vector.x() + 2.0 * (w * cx + ccx),
                vector.y() + 2.0 * (w * cy + ccy),
                vector.z() + 2.0 * (w * cz + ccz));
    }

    /**
     * Rotate a free vector from world axes back onto model axes.
     *
     * @param vector the world-space vector
     * @return the same quantity expressed on model axes
     */
    public ModelVector unrotate(WorldVector vector) {
        double cx = -y * vector.z() + z * vector.y();
        double cy = -z * vector.x() + x * vector.z();
        double cz = -x * vector.y() + y * vector.x();
        double ccx = -y * cz + z * cy;
        double ccy = -z * cx + x * cz;
        double ccz = -x * cy + y * cx;
        return new ModelVector(
                vector.x() + 2.0 * (w * cx + ccx),
                vector.y() + 2.0 * (w * cy + ccy),
                vector.z() + 2.0 * (w * cz + ccz));
    }
}
