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
     * @param facing the block's facing, in block space
     * @return the same direction on ship axes, unit length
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
     * @param axis a ship-local direction that lies exactly along one axis
     * @return the facing it names
     * @throws IllegalArgumentException when the vector is not exactly one axis
     */
    public static BlockFacing facingOf(ModelVector axis) {
        Objects.requireNonNull(axis, "axis");
        for (BlockFacing facing : BlockFacing.values()) {
            if (shipLocalAxis(facing).equals(axis)) {
                return facing;
            }
        }
        throw new IllegalArgumentException(axis + " does not lie along a single block axis");
    }
}
