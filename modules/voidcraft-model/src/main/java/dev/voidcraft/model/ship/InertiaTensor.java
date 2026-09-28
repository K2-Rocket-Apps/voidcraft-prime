package dev.voidcraft.model.ship;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * A 3×3 inertia tensor in kg·m².
 *
 * <p>Nine named components rather than a matrix type, because until Issue #12 nothing in the Ship
 * API multiplied this and a matrix class would be a place for a silent row-versus-column convention
 * error. Issue #11 recorded the tensor Valkyrien Skies reports on
 * {@link dev.voidcraft.model.physics.PhysicsForceSnapshot}; ADR-0014 is the record of Issue #12
 * consuming it on {@link ShipKinematics} as taken about the game-thread centre of mass on model
 * axes, which is the only reading consistent with ADR-0011 D2's measurement that the engine takes a
 * force's torque about the centre of mass. {@link #times(ModelVector)} is the one multiplication
 * that consumption needs, stated row-major so the convention is written down rather than assumed.
 *
 * @param ixx kg·m² about the local x axis
 * @param ixy the xy product of inertia, kg·m²
 * @param ixz the xz product of inertia, kg·m²
 * @param iyx the yx product of inertia, kg·m²
 * @param iyy kg·m² about the local y axis
 * @param iyz the yz product of inertia, kg·m²
 * @param izx the zx product of inertia, kg·m²
 * @param izy the zy product of inertia, kg·m²
 * @param izz kg·m² about the local z axis
 */
public record InertiaTensor(
        double ixx, double ixy, double ixz,
        double iyx, double iyy, double iyz,
        double izx, double izy, double izz) {

    public InertiaTensor {
        if (!Double.isFinite(ixx) || !Double.isFinite(ixy) || !Double.isFinite(ixz)
                || !Double.isFinite(iyx) || !Double.isFinite(iyy) || !Double.isFinite(iyz)
                || !Double.isFinite(izx) || !Double.isFinite(izy) || !Double.isFinite(izz)) {
            throw new IllegalArgumentException("inertia tensor components must be finite");
        }
    }

    /**
     * Builds a tensor from row-major components, matching JOML {@code Matrix3dc} {@code m00..m22}.
     *
     * @param m00 Ixx
     * @param m01 Ixy
     * @param m02 Ixz
     * @param m10 Iyx
     * @param m11 Iyy
     * @param m12 Iyz
     * @param m20 Izx
     * @param m21 Izy
     * @param m22 Izz
     * @return the tensor
     */
    public static InertiaTensor rowMajor(
            double m00, double m01, double m02,
            double m10, double m11, double m12,
            double m20, double m21, double m22) {
        return new InertiaTensor(m00, m01, m02, m10, m11, m12, m20, m21, m22);
    }

    /**
     * Ixx + Iyy + Izz. Invariant under orthonormal change of axes, and the quantity Issue #5's
     * capability probe already recorded as {@code momentOfInertiaTrace}.
     *
     * @return the trace, in kg·m²
     */
    public double trace() {
        return ixx + iyy + izz;
    }

    /**
     * This tensor applied to a vector on the same axes: {@code I · v}, row-major.
     *
     * <p>For an angular acceleration α about the point this tensor is taken about, the demanded
     * torque is {@code I · α}. That is the conversion ADR-0014's control allocator runs; gyroscopic
     * terms ({@code ω × Iω}) are deliberately not added here, because the allocator demands a
     * change relative to current motion and the physics backend integrates the full dynamics.
     *
     * @param vector the vector to transform, on the tensor's axes
     * @return {@code I · v}, on the same axes
     */
    public ModelVector times(ModelVector vector) {
        Objects.requireNonNull(vector, "vector");
        return new ModelVector(
                ixx * vector.x() + ixy * vector.y() + ixz * vector.z(),
                iyx * vector.x() + iyy * vector.y() + iyz * vector.z(),
                izx * vector.x() + izy * vector.y() + izz * vector.z());
    }

    /**
     * The determinant of this tensor, row-major.
     *
     * @return {@code det(I)}, in (kg·m²)³
     */
    public double determinant() {
        return ixx * (iyy * izz - iyz * izy)
                - ixy * (iyx * izz - iyz * izx)
                + ixz * (iyx * izy - iyy * izx);
    }

    /**
     * Whether {@link #inverseTimes} can answer: the determinant is finite and not vanishingly small
     * relative to the tensor's own scale.
     *
     * <p>The threshold is relative, {@code |det| > 1e-12 · (trace/3)³}, because a hull's tensor spans
     * ten orders of magnitude between a one-block drone and a capital ship, and an absolute threshold
     * would call the drone singular or the capital ship invertible when it is not.
     *
     * @return true when the inverse exists and is usable
     */
    public boolean invertible() {
        double determinant = determinant();
        double scale = Math.abs(trace()) / 3.0;
        return Double.isFinite(determinant) && scale > 0.0
                && Math.abs(determinant) > 1e-12 * scale * scale * scale;
    }

    /**
     * The inverse of this tensor applied to a vector on the same axes: {@code I⁻¹ · v}, by the
     * adjugate.
     *
     * <p>This is the one inverse the repository uses. It was private to {@code FakeShipWorld}'s
     * wrench integration until the tractor beam's effective mass (ADR-0072) needed exactly the same
     * operation, and two copies of an adjugate are two places for a transposition error; both now
     * call this one, and {@code InertiaTensorInverseTest} pins it against a known inverse, a rotated
     * tensor, and {@code I · (I⁻¹ · v) = v}.
     *
     * @param vector the vector to transform, on the tensor's axes
     * @return {@code I⁻¹ · v}, on the same axes
     * @throws IllegalStateException when the tensor is not {@link #invertible()}
     */
    public ModelVector inverseTimes(ModelVector vector) {
        Objects.requireNonNull(vector, "vector");
        double determinant = determinant();
        if (!invertible()) {
            throw new IllegalStateException("inertia tensor is not invertible; determinant " + determinant);
        }
        double a = ixx;
        double b = ixy;
        double c = ixz;
        double d = iyx;
        double e = iyy;
        double f = iyz;
        double g = izx;
        double h = izy;
        double i = izz;
        double x = vector.x();
        double y = vector.y();
        double z = vector.z();
        double outX = (e * i - f * h) * x + (c * h - b * i) * y + (b * f - c * e) * z;
        double outY = (f * g - d * i) * x + (a * i - c * g) * y + (c * d - a * f) * z;
        double outZ = (d * h - e * g) * x + (b * g - a * h) * y + (a * e - b * d) * z;
        return new ModelVector(outX / determinant, outY / determinant, outZ / determinant);
    }
}
