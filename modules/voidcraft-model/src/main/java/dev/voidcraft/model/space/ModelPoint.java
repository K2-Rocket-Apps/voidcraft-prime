package dev.voidcraft.model.space;

/**
 * A location in a ship's own continuous space, in metres.
 *
 * <p>This is the space the ship's blocks are authored in. Valkyrien Skies calls it the shipyard;
 * its transform API calls it model. The origin is arbitrary but fixed for the ship's lifetime, so
 * a model point means the same physical part of the ship whatever the ship is doing.
 *
 * <p><b>Precision.</b> A model coordinate is <i>not</i> necessarily small — Valkyrien Skies places
 * shipyard coordinates far from the origin, and a review measured what that costs. What is small is
 * a model point's <i>difference from the frame's anchor</i>, because that difference is bounded by
 * the ship's own extent. That is what {@link ShipFrame} is anchored for: it takes the difference
 * first, while both numbers are large and close together, rather than rotating a large number and
 * subtracting afterwards.
 *
 * @param x metres along the ship's local x axis
 * @param y metres along the ship's local y axis
 * @param z metres along the ship's local z axis
 */
public record ModelPoint(double x, double y, double z) implements SpatialValue {

    /** The ship's model-space origin. */
    public static final ModelPoint ORIGIN = new ModelPoint(0, 0, 0);

    public ModelPoint {
        Coordinates.requireFinite(x, y, z);
    }

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.MODEL;
    }

    /**
     * The displacement from another model point to this one.
     *
     * <p>This is how a torque arm is built: {@code application.minus(centreOfMass).cross(force)}.
     *
     * @param origin the point to measure from
     * @return this point minus {@code origin}, as a free vector
     */
    public ModelVector minus(ModelPoint origin) {
        return new ModelVector(x - origin.x, y - origin.y, z - origin.z);
    }

    /**
     * This point displaced by a free vector.
     *
     * @param offset the displacement
     * @return the displaced point
     */
    public ModelPoint plus(ModelVector offset) {
        return new ModelPoint(x + offset.x(), y + offset.y(), z + offset.z());
    }

    /**
     * The block cell that contains this point.
     *
     * <p>Floors on every axis, so the cell below the origin is {@code -1} and not {@code 0}.
     *
     * @return the containing cell
     * @throws IllegalArgumentException when a coordinate is outside the range a block index can
     *     hold. A ship-local coordinate that large is a caller defect rather than a fault, and it
     *     is rejected in this API's own vocabulary rather than as a bare {@code ArithmeticException}
     *     from an arithmetic helper
     */
    public BlockCell containingCell() {
        return new BlockCell(toCellIndex(x, "x"), toCellIndex(y, "y"), toCellIndex(z, "z"));
    }

    private static int toCellIndex(double coordinate, String axis) {
        double floored = Math.floor(coordinate);
        if (floored < Integer.MIN_VALUE || floored > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "model " + axis + " coordinate " + coordinate + " is outside block index range");
        }
        return (int) floored;
    }
}
