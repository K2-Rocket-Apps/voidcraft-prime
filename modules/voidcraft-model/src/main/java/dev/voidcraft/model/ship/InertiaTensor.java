package dev.voidcraft.model.ship;

/**
 * A 3×3 inertia tensor in kg·m².
 *
 * <p>Nine named components rather than a matrix type, because nothing in the Ship API multiplies
 * this yet and a matrix class would be a place for a silent row-versus-column convention error.
 * Issue #11 recorded the tensor Valkyrien Skies reports on
 * {@link dev.voidcraft.model.physics.PhysicsForceSnapshot}. Which point a solver should take
 * those numbers about is still unconsumed; no caller may treat them as a control-allocation input.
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
}
