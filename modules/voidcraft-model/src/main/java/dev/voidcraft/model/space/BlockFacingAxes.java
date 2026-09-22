package dev.voidcraft.model.space;

import java.util.Objects;

/**
 * The named conversion boundary between a block's facing and ship-local model axes.
 *
 * <p>AGENTS.md: "Ship-local space is explicit. Never mix world, ship, block, render, or physics
 * coordinates without named conversion boundaries and tests." A {@link BlockFacing} is a
 * {@link CoordinateSpace#BLOCK} value and a {@link ModelVector} is a
 * {@link CoordinateSpace#MODEL} one, so the step between them is a conversion and this class is
 * where it happens. Nothing else in the repository may reconstruct it inline: a second copy is
 * how a thruster bank ends up half correct and a hull yaws when it was asked to accelerate.
 *
 * <p><b>Why the conversion is this short.</b> Valkyrien Skies keeps a ship's blocks in an
 * axis-aligned shipyard region whose block grid <i>is</i> the ship's own model grid — that is the
 * same assumption {@link BlockCell} already encodes when it answers {@link BlockCell#centreInModel()}
 * with the integer coordinate plus a half. So the axes agree by construction and the conversion is
 * a relabelling, not a rotation. It still gets a name and a test, for two reasons: the relabelling
 * is only correct while that assumption holds, and a unit-length model axis is a different kind of
 * value from a whole-cell step even when the three numbers match.
 *
 * <p>Every vector this class returns is unit length, so a caller may hand one straight to
 * {@link dev.voidcraft.model.propulsion.ActuatorDescriptor} or
 * {@link dev.voidcraft.model.propulsion.AlignmentConstraint} without normalising it again.
 */
public final class BlockFacingAxes {

    private BlockFacingAxes() {
    }

    /**
     * The ship-local unit axis a block facing points along.
     *
     * <p><b>Never returns a negative zero</b>, and callers depend on it. The components are built
     * from {@code int} steps, so a zero component is {@code +0.0}; the obvious future
     * simplification of {@link #opposedShipLocalAxis} to {@code shipLocalAxis(facing).scaled(-1.0)}
     * would turn every zero component into {@code -0.0}, and {@code ModelVector} is a record of
     * doubles whose {@code equals} uses {@link Double#compare}, so {@code -0.0 != 0.0}. The
     * placement comparison in {@code IncrementalComponentDiscovery} and the exact assertions in
     * {@code VsBlockFacingParityTest} both rest on this.
     *
     * @param facing the block's facing, in block space
     * @return the same direction on ship axes, unit length, with no negative zero component
     */
    public static ModelVector shipLocalAxis(BlockFacing facing) {
        Objects.requireNonNull(facing, "facing");
        return new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ());
    }

    /**
     * The ship-local unit axis pointing the other way.
     *
     * <p>Named rather than left to callers because the interesting consumer negates: a thruster's
     * nozzle points where the exhaust goes and the force on the hull is the opposite, and
     * {@code ActuatorDescriptor} is explicit that its direction "is the direction of force on the
     * ship, not the exhaust direction".
     *
     * @param facing the block's facing, in block space
     * @return the opposed direction on ship axes, unit length
     */
    public static ModelVector opposedShipLocalAxis(BlockFacing facing) {
        Objects.requireNonNull(facing, "facing");
        return shipLocalAxis(facing.opposite());
    }

    /**
     * The facing whose axis this vector lies exactly along.
     *
     * <p>The inverse of {@link #shipLocalAxis}, for a round-trip test and for a fixture that
     * states a layout in model axes and needs the block facing that would produce it. It refuses
     * anything that is not exactly an axis: this is a boundary check, not a snap, and rounding an
     * off-axis vector here would hide the caller's real defect.
     *
     * <p><b>Compared numerically rather than by {@code ModelVector.equals}, and that is not a
     * style choice.</b> A record's {@code equals} compares doubles with {@link Double#compare},
     * so {@code -0.0 != 0.0} — and the single most obvious argument to this method,
     * {@code ActuatorPlumeSample.exhaustDirection()}, is {@code thrustDirection.scaled(-1.0)},
     * which turns both zero components of any axis into {@code -0.0}. With record equality
     * "which block face is this plume coming out of?" threw for all six facings, with a message
     * that read as though the caller had passed an off-axis vector. {@code ==} on doubles treats
     * {@code -0.0 == 0.0}, which is the comparison this boundary actually means.
     *
     * @param axis a ship-local direction that lies exactly along one axis; a signed zero
     *     component is accepted as zero
     * @return the facing it names
     * @throws IllegalArgumentException when the vector is not exactly one axis
     */
    public static BlockFacing facingOf(ModelVector axis) {
        Objects.requireNonNull(axis, "axis");
        for (BlockFacing facing : BlockFacing.values()) {
            if (axis.x() == facing.stepX() && axis.y() == facing.stepY()
                    && axis.z() == facing.stepZ()) {
                return facing;
            }
        }
        throw new IllegalArgumentException(axis + " does not lie along a single block axis");
    }
}
