package dev.voidcraft.model.space;

/**
 * A location in a Minecraft dimension, in metres.
 *
 * <p>The dimension itself is not part of this value: carrying it here would make every arithmetic
 * result claim a dimension it did not check. The dimension travels with the {@link ShipFrame} or
 * the query that produced the point.
 *
 * <p><b>Precision.</b> Minecraft's world limit is roughly &plusmn;30,000,000 m, where a
 * {@code double} resolves about 4&nbsp;nm. That is far below block resolution, so world-space
 * arithmetic is exact enough anywhere in the world — provided differences are taken before
 * rotation rather than after, which is what {@link ShipFrame} does.
 *
 * @param x metres east
 * @param y metres up
 * @param z metres south
 */
public record WorldPoint(double x, double y, double z) implements SpatialValue {

    /** The dimension origin. */
    public static final WorldPoint ORIGIN = new WorldPoint(0, 0, 0);

    public WorldPoint {
        Coordinates.requireFinite(x, y, z);
    }

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.WORLD;
    }

    /**
     * The displacement from another world point to this one.
     *
     * @param origin the point to measure from
     * @return this point minus {@code origin}, as a free vector
     */
    public WorldVector minus(WorldPoint origin) {
        return new WorldVector(x - origin.x, y - origin.y, z - origin.z);
    }

    /**
     * This point displaced by a free vector.
     *
     * @param offset the displacement
     * @return the displaced point
     */
    public WorldPoint plus(WorldVector offset) {
        return new WorldPoint(x + offset.x(), y + offset.y(), z + offset.z());
    }

    /**
     * Straight-line distance to another world point, in metres.
     *
     * @param other the other point
     * @return the distance
     */
    public double distanceTo(WorldPoint other) {
        return Coordinates.length(x - other.x, y - other.y, z - other.z);
    }
}
