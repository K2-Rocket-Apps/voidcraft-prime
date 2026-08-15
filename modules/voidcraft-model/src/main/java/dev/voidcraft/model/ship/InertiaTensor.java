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
}
