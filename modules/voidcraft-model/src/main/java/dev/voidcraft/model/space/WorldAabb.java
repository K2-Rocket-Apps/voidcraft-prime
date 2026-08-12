package dev.voidcraft.model.space;

import java.util.Objects;

/**
 * An axis-aligned world-space box in one dimension.
 *
 * <p>Used to ask which ships a region of the world intersects. The dimension is part of the value
 * because a box without one would silently match ships in another dimension.
 *
 * @param dimension the dimension the box lives in
 * @param min the minimum corner
 * @param max the maximum corner
 */
public record WorldAabb(DimensionKey dimension, WorldPoint min, WorldPoint max) {

    public WorldAabb {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException("box minimum " + min + " exceeds maximum " + max);
        }
    }

    /**
     * Build a box around a centre point.
     *
     * @param dimension the dimension the box lives in
     * @param centre the centre of the box
     * @param radiusMetres half the box's edge length; must be finite and non-negative
     * @return the box
     */
    public static WorldAabb around(DimensionKey dimension, WorldPoint centre, double radiusMetres) {
        Objects.requireNonNull(centre, "centre");
        if (!Double.isFinite(radiusMetres) || radiusMetres < 0.0) {
            throw new IllegalArgumentException("radius must be finite and non-negative, got " + radiusMetres);
        }
        return new WorldAabb(
                dimension,
                new WorldPoint(centre.x() - radiusMetres, centre.y() - radiusMetres, centre.z() - radiusMetres),
                new WorldPoint(centre.x() + radiusMetres, centre.y() + radiusMetres, centre.z() + radiusMetres));
    }

    /**
     * Whether a point falls inside this box.
     *
     * @param dimensionOfPoint the dimension the point was measured in
     * @param point the point to test
     * @return true when the dimensions match and the point is within the inclusive bounds
     */
    public boolean contains(DimensionKey dimensionOfPoint, WorldPoint point) {
        return dimension.equals(dimensionOfPoint)
                && point.x() >= min.x() && point.x() <= max.x()
                && point.y() >= min.y() && point.y() <= max.y()
                && point.z() >= min.z() && point.z() <= max.z();
    }
}
