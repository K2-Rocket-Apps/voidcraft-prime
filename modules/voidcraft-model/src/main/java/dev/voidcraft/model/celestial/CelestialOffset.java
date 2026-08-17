package dev.voidcraft.model.celestial;

import dev.voidcraft.model.space.CoordinateSpace;
import dev.voidcraft.model.space.SpatialValue;

/**
 * A free displacement in celestial registry space, in exact whole metres.
 *
 * <p>The difference of two {@link CelestialPoint}s. It is a vector, not a point: it transforms by
 * rotation and scale alone, which is what {@code SystemDescriptor} relies on when it converts a
 * registry separation into world metres.
 *
 * @param x metres along the registry x axis
 * @param y metres along the registry y axis
 * @param z metres along the registry z axis
 */
public record CelestialOffset(long x, long y, long z) implements SpatialValue {

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.CELESTIAL;
    }

    /**
     * The length in metres.
     *
     * <p>Computed in {@code double} via {@link Math#hypot}-free scaling: the components are
     * widened after the exact integer subtraction that produced them, so the only error is the
     * final square root's.
     *
     * @return the length in metres
     */
    public double lengthMetres() {
        double dx = (double) x;
        double dy = (double) y;
        double dz = (double) z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
