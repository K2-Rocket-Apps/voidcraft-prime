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

    /** No displacement. */
    public static final CelestialOffset ZERO = new CelestialOffset(0, 0, 0);

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.CELESTIAL;
    }

    /**
     * The squared length, exact when it fits and saturated when it does not.
     *
     * <p>Squaring 8e18 overflows a {@code long} by a wide margin, so this is exact only for
     * separations up to about 1.7e9&nbsp;m — which covers a planetary system's inner region and
     * nothing further. Beyond that it returns {@link Long#MAX_VALUE}, and the saturation is
     * reported rather than wrapped so a comparison against it can never silently invert.
     * {@link #lengthMetres()} is the method for astronomical separations.
     *
     * @return the exact squared length in square metres, or {@link Long#MAX_VALUE} on overflow
     */
    public long lengthSquaredMetres() {
        try {
            return Math.addExact(
                    Math.addExact(Math.multiplyExact(x, x), Math.multiplyExact(y, y)),
                    Math.multiplyExact(z, z));
        } catch (ArithmeticException saturated) {
            return Long.MAX_VALUE;
        }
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
