package dev.voidcraft.model.space;

/**
 * A free vector on world axes.
 *
 * <p>ADR-0006 uses "vector" for what the planning documents call a direction: a quantity with no
 * position. A unit heading, a velocity in m/s, a force in newtons, and a torque in newton-metres
 * are all free vectors, and all of them transform by rotation alone — never by translation, never
 * by ship scale. The unit is fixed by the field that holds the vector, not by this type.
 *
 * @param x the east component
 * @param y the up component
 * @param z the south component
 */
public record WorldVector(double x, double y, double z) implements SpatialValue {

    /** The zero vector. */
    public static final WorldVector ZERO = new WorldVector(0, 0, 0);

    public WorldVector {
        Coordinates.requireFinite(x, y, z);
    }

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.WORLD;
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
    public WorldVector scaled(double factor) {
        return new WorldVector(x * factor, y * factor, z * factor);
    }

    /**
     * The sum of this vector and another on the same axes.
     *
     * @param other the vector to add
     * @return the sum
     */
    public WorldVector plus(WorldVector other) {
        return new WorldVector(x + other.x, y + other.y, z + other.z);
    }

    /**
     * The cross product of this vector with another on the same axes.
     *
     * @param other the right-hand operand
     * @return the cross product
     */
    public WorldVector cross(WorldVector other) {
        return new WorldVector(
                y * other.z - z * other.y,
                z * other.x - x * other.z,
                x * other.y - y * other.x);
    }

    /**
     * The difference of this vector and another on the same axes.
     *
     * @param other the vector to subtract
     * @return this minus other
     */
    public WorldVector minus(WorldVector other) {
        return new WorldVector(x - other.x, y - other.y, z - other.z);
    }

    /**
     * The dot product of this vector with another on the same axes.
     *
     * @param other the other operand
     * @return the dot product
     */
    public double dot(WorldVector other) {
        return x * other.x + y * other.y + z * other.z;
    }
}
