package dev.voidcraft.model.space;

/**
 * A free vector on a ship's own axes.
 *
 * <p>{@link CoordinateSpace#MODEL} and {@link CoordinateSpace#BODY} share axes and differ only in
 * origin, so a free vector expressed on ship axes has one type rather than two. A body-space force
 * and a model-space force are the same three numbers; only the point they are applied at differs,
 * and that is a {@link BodyOffset} or a {@link ModelPoint} rather than a vector.
 *
 * @param x the component along the ship's local x axis
 * @param y the component along the ship's local y axis
 * @param z the component along the ship's local z axis
 */
public record ModelVector(double x, double y, double z) implements SpatialValue {

    /** The zero vector. */
    public static final ModelVector ZERO = new ModelVector(0, 0, 0);

    public ModelVector {
        Coordinates.requireFinite(x, y, z);
    }

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.MODEL;
    }

    /**
     * The magnitude of this vector, in whatever unit it holds.
     *
     * @return the length
     */
    public double length() {
        return Coordinates.length(x, y, z);
    }

    /**
     * This vector scaled by a dimensionless factor.
     *
     * @param factor the factor
     * @return the scaled vector
     */
    public ModelVector scaled(double factor) {
        return new ModelVector(x * factor, y * factor, z * factor);
    }

    /**
     * The sum of this vector and another on the same axes.
     *
     * @param other the vector to add
     * @return the sum
     */
    public ModelVector plus(ModelVector other) {
        return new ModelVector(x + other.x, y + other.y, z + other.z);
    }

    /**
     * The difference of this vector and another on the same axes.
     *
     * @param other the vector to subtract
     * @return this minus other
     */
    public ModelVector minus(ModelVector other) {
        return new ModelVector(x - other.x, y - other.y, z - other.z);
    }

    /**
     * The dot product of this vector with another on the same axes.
     *
     * <p>Issue #12's feasibility reduction compares a thrust axis with a requested direction; the
     * cosine it needs is this product over the two lengths.
     *
     * @param other the other operand
     * @return the dot product
     */
    public double dot(ModelVector other) {
        return x * other.x + y * other.y + z * other.z;
    }

    /**
     * The cross product of this vector with another on the same axes.
     *
     * <p>An arm crossed with a force is the torque that force produces about the point the arm was
     * measured from.
     *
     * @param other the right-hand operand
     * @return the cross product
     */
    public ModelVector cross(ModelVector other) {
        return new ModelVector(
                y * other.z - z * other.y,
                z * other.x - x * other.z,
                x * other.y - y * other.x);
    }
}
