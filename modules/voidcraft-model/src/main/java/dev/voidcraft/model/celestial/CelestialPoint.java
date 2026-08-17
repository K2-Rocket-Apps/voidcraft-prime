package dev.voidcraft.model.celestial;

import dev.voidcraft.model.space.CoordinateSpace;
import dev.voidcraft.model.space.SpatialValue;

/**
 * A location in the celestial registry, in exact whole metres.
 *
 * <p><b>Why {@code long} and not {@code double}.</b> A double loses whole-metre resolution above
 * 2<sup>53</sup>&nbsp;m (about 0.95 light-years), and every star in a playable neighbourhood is
 * further away than that. A registry stored in doubles would give two servers, a save file, and a
 * reconnecting client three different answers for the same star's position, and the difference
 * would grow with distance. Whole metres in a {@code long} are exact, serialise byte-for-byte,
 * and compare without a tolerance.
 *
 * <p><b>Bound.</b> Each component is limited to {@link #MAX_METRES}, about 423 light-years. The
 * bound is not cosmetic: it is under half of {@code Long.MAX_VALUE} (4.611e18) and a round number,
 * so the difference of any two registry points fits in a {@code long} and
 * {@link #minus(CelestialPoint)} can never overflow. ADR-0025 D3 records that the registry
 * describes a local volume rather than a galaxy, and this is where that decision is enforced.
 *
 * <p>Nothing is simulated at these coordinates. A body's playable position is its
 * {@code SystemDescriptor} projection into {@link CoordinateSpace#WORLD}.
 *
 * @param x metres east of the registry origin
 * @param y metres north of the registry plane
 * @param z metres south of the registry origin
 */
public record CelestialPoint(long x, long y, long z) implements SpatialValue {

    /**
     * The largest magnitude any component may take, in metres — about 423 light-years.
     *
     * <p>Two points at opposite extremes differ by 8e18&nbsp;m, inside {@code Long.MAX_VALUE}'s
     * 9.223e18. That headroom is the whole reason for the bound.
     */
    public static final long MAX_METRES = 4_000_000_000_000_000_000L;

    /** The registry origin. */
    public static final CelestialPoint ORIGIN = new CelestialPoint(0, 0, 0);

    public CelestialPoint {
        requireInBound(x, "x");
        requireInBound(y, "y");
        requireInBound(z, "z");
    }

    /**
     * Whether a component magnitude is inside the registry bound.
     *
     * @param metres the component
     * @return true when the point may hold it
     */
    public static boolean isInBound(long metres) {
        return metres >= -MAX_METRES && metres <= MAX_METRES;
    }

    /**
     * The displacement from another registry point to this one, exact.
     *
     * @param origin the point to measure from
     * @return this point minus {@code origin}
     */
    public CelestialOffset minus(CelestialPoint origin) {
        return new CelestialOffset(x - origin.x, y - origin.y, z - origin.z);
    }

    /**
     * This point displaced by an offset.
     *
     * @param offset the displacement
     * @return the displaced point
     * @throws IllegalArgumentException when the result leaves the registry bound
     */
    public CelestialPoint plus(CelestialOffset offset) {
        return new CelestialPoint(
                Math.addExact(x, offset.x()),
                Math.addExact(y, offset.y()),
                Math.addExact(z, offset.z()));
    }

    /**
     * Straight-line distance to another registry point, in metres.
     *
     * <p>The difference is taken exactly in {@code long} and only then widened, so the result is
     * as accurate as a {@code double} can be for that separation — about 1&nbsp;m of resolution at
     * a light-year, and better closer in. There is deliberately no exact squared-length
     * comparison: squaring a registry separation overflows a {@code long} for anything past about
     * 1.7e9&nbsp;m, so the method would be exact only over a range nothing needs it for.
     *
     * @param other the other point
     * @return the distance in metres
     */
    public double distanceMetresTo(CelestialPoint other) {
        return minus(other).lengthMetres();
    }

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.CELESTIAL;
    }

    private static void requireInBound(long metres, String axis) {
        if (!isInBound(metres)) {
            throw new IllegalArgumentException(
                    "celestial " + axis + " must be within +/-" + MAX_METRES + " m, got " + metres);
        }
    }
}
