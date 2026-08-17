package dev.voidcraft.model.celestial;

import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * How one star system's registry coordinates map into the space dimension (ADR-0025 D3).
 *
 * <p>The whole registry is never mapped. A system's root body sits at the centre of its anchor
 * sector, and registry offsets from that root are divided by {@link #metresPerWorldMetre} to reach
 * world metres. Two consequences are the point of the design:
 *
 * <ul>
 *   <li><b>Distances are compressed, not faked.</b> A 1.5e11&nbsp;m orbit at
 *       {@code metresPerWorldMetre = 100000} is 1.5e6 world metres — a real flight across a real
 *       sector, rather than a loading screen. The compression factor is per system, so a dense
 *       inner system and a wide binary can each get a playable scale.
 *   <li><b>Nothing outside the envelope exists in world space.</b> A body whose projection falls
 *       outside the layout is refused rather than clamped. Clamping would put two bodies at one
 *       world point and let a ship "arrive" at the wrong one.
 * </ul>
 *
 * <p>The conversion is deliberately lossy in one direction and named as such: registry metres are
 * exact, world metres are doubles, and {@link #celestialPointOf} quantises to the scale factor.
 * That quantum — {@code metresPerWorldMetre} metres — is the accuracy of any statement about
 * where a ship is in registry terms, and the record publishes it rather than hiding it in a
 * rounding mode.
 *
 * @param key the system's root body key
 * @param origin the registry position the anchor sector's centre represents
 * @param anchorSector the sector whose centre the origin maps onto
 * @param metresPerWorldMetre how many registry metres one world metre represents; at least one
 */
public record SystemDescriptor(
        CelestialKey key, CelestialPoint origin, SectorIndex anchorSector,
        long metresPerWorldMetre) {

    /**
     * The largest compression factor.
     *
     * <p>Bounded so that {@link #celestialPointOf} cannot overflow: the envelope is at most
     * 7.5e6&nbsp;world&nbsp;m, and 7.5e6 times this is 7.5e15, well inside
     * {@link CelestialPoint#MAX_METRES}.
     */
    public static final long MAX_METRES_PER_WORLD_METRE = 1_000_000_000L;

    public SystemDescriptor {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(anchorSector, "anchorSector");
        if (metresPerWorldMetre < 1 || metresPerWorldMetre > MAX_METRES_PER_WORLD_METRE) {
            throw new IllegalArgumentException(
                    "metresPerWorldMetre must be in [1, " + MAX_METRES_PER_WORLD_METRE + "], got "
                            + metresPerWorldMetre);
        }
    }

    /**
     * Where a registry position falls in the space dimension.
     *
     * @param point the registry position
     * @param layout the sector layout
     * @return the world point, or {@link SpaceFaultCode#SYSTEM_EXTENT_EXCEEDED} when the
     *     projection leaves the envelope, or {@link SpaceFaultCode#OUTSIDE_ENVELOPE} when the
     *     anchor sector is not one the layout has
     */
    public SpaceResult<WorldPoint> worldPointOf(CelestialPoint point, SectorLayout layout) {
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(layout, "layout");
        SpaceResult<WorldPoint> centre = layout.centreOf(anchorSector);
        if (!centre.isAvailable()) {
            return centre;
        }
        WorldPoint anchor = centre.orElseThrow();
        CelestialOffset offset = point.minus(origin);
        double scale = (double) metresPerWorldMetre;
        WorldPoint projected = new WorldPoint(
                anchor.x() + offset.x() / scale,
                anchor.y() + offset.y() / scale,
                anchor.z() + offset.z() / scale);
        if (!layout.containsPoint(projected)) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.SYSTEM_EXTENT_EXCEEDED, key + " at " + projected);
        }
        return SpaceResult.of(projected);
    }

    /**
     * Which registry position a world point corresponds to, quantised to
     * {@link #metresPerWorldMetre}.
     *
     * <p>Ties round away from zero so that symmetric world positions produce symmetric registry
     * positions; {@link Math#round}'s tie-to-positive-infinity would not.
     *
     * @param point the world point
     * @param layout the sector layout
     * @return the registry position, or a fault when the point is outside the envelope or the
     *     anchor sector is unknown
     */
    public SpaceResult<CelestialPoint> celestialPointOf(WorldPoint point, SectorLayout layout) {
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(layout, "layout");
        if (!layout.containsPoint(point)) {
            return SpaceResult.unavailable(SpaceFaultCode.OUTSIDE_ENVELOPE, point.toString());
        }
        SpaceResult<WorldPoint> centre = layout.centreOf(anchorSector);
        if (!centre.isAvailable()) {
            return SpaceResult.unavailable(centre.fault().orElseThrow());
        }
        WorldPoint anchor = centre.orElseThrow();
        double scale = (double) metresPerWorldMetre;
        long dx = CelestialEphemeris.roundHalfAwayFromZero((point.x() - anchor.x()) * scale);
        long dy = CelestialEphemeris.roundHalfAwayFromZero((point.y() - anchor.y()) * scale);
        long dz = CelestialEphemeris.roundHalfAwayFromZero((point.z() - anchor.z()) * scale);
        long x = origin.x() + dx;
        long y = origin.y() + dy;
        long z = origin.z() + dz;
        if (!CelestialPoint.isInBound(x) || !CelestialPoint.isInBound(y)
                || !CelestialPoint.isInBound(z)) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.SYSTEM_EXTENT_EXCEEDED, key + " from " + point);
        }
        return SpaceResult.of(new CelestialPoint(x, y, z));
    }
}
