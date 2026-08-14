package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

/**
 * Configurable axis-aligned field box in ship-local model space.
 *
 * <p>Classification is bounded arithmetic against this box, never a block scan or mesh
 * intersection. The box is authored in model metres so a transform change moves it in the world
 * without rewriting the geometry.
 *
 * <p>Occupancy uses the metre-valued surface epsilon on each axis independently: a point is interior
 * when it is more than {@code surfaceEpsilonMetres} inside every face, exterior when it is more
 * than that past any face, and otherwise on the surface band. Normalising a single epsilon by the
 * smallest half-extent would make a 32x16x32 m field treat a micrometre gap on the long axis as
 * surface.</p>
 *
 * @param origin the classification origin, typically the geometric centre of the field
 * @param halfExtents positive half-size along ship X, Y, Z
 * @param surfaceEpsilonMetres thickness of the surface band, in metres before normalisation
 * @param maxNormalizedDistance impacts whose Chebyshev offset exceeds this are {@code INVALID}
 * @param interiorPolicy what to do with a strictly interior point
 * @param outsidePolicy what to do with a point outside the box but inside the far-field bound
 * @param tieOrder permutation of all six regions used when two or more axes tie
 */
public record ShieldFieldGeometry(
        ModelPoint origin,
        ModelVector halfExtents,
        double surfaceEpsilonMetres,
        double maxNormalizedDistance,
        ShieldInteriorPolicy interiorPolicy,
        ShieldOutsidePolicy outsidePolicy,
        List<ShieldRegion> tieOrder) {

    public ShieldFieldGeometry {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(halfExtents, "halfExtents");
        Objects.requireNonNull(interiorPolicy, "interiorPolicy");
        Objects.requireNonNull(outsidePolicy, "outsidePolicy");
        Objects.requireNonNull(tieOrder, "tieOrder");
        if (!(halfExtents.x() > 0.0) || !(halfExtents.y() > 0.0) || !(halfExtents.z() > 0.0)) {
            throw new IllegalArgumentException(
                    "shield half-extents must be positive, got " + halfExtents);
        }
        if (!Double.isFinite(surfaceEpsilonMetres) || surfaceEpsilonMetres < 0.0) {
            throw new IllegalArgumentException(
                    "surface epsilon must be finite and non-negative, got " + surfaceEpsilonMetres);
        }
        if (!Double.isFinite(maxNormalizedDistance) || maxNormalizedDistance < 1.0) {
            throw new IllegalArgumentException(
                    "max normalised distance must be finite and at least 1, got "
                            + maxNormalizedDistance);
        }
        tieOrder = List.copyOf(tieOrder);
        if (tieOrder.size() != ShieldRegion.values().length) {
            throw new IllegalArgumentException(
                    "tie order must name every region once, got " + tieOrder);
        }
        EnumSet<ShieldRegion> seen = EnumSet.noneOf(ShieldRegion.class);
        for (ShieldRegion region : tieOrder) {
            Objects.requireNonNull(region, "tieOrder region");
            if (!seen.add(region)) {
                throw new IllegalArgumentException("tie order repeats " + region);
            }
        }
    }

    /**
     * Production default: a 32×16×32 m box about the model origin, classify interior by incoming
     * direction, classify near-field misses by offset, refuse beyond eight half-extents.
     *
     * @return the default geometry
     */
    public static ShieldFieldGeometry standard() {
        return new ShieldFieldGeometry(
                ModelPoint.ORIGIN,
                new ModelVector(16.0, 8.0, 16.0),
                1.0e-6,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    /**
     * Unit box about the origin, used by golden tests so face centres sit at {@code ±1}.
     *
     * @return a 2 m cube
     */
    public static ShieldFieldGeometry unitBox() {
        return new ShieldFieldGeometry(
                ModelPoint.ORIGIN,
                new ModelVector(1.0, 1.0, 1.0),
                1.0e-9,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    /**
     * The surface band in normalised coordinates on the tightest axis. Classification occupancy
     * does not use this; it compares metres per axis. Kept so a diagnostic can print the tightest
     * normalised band.
     *
     * @return a non-negative normalised epsilon
     */
    public double normalizedSurfaceEpsilon() {
        double smallest = Math.min(halfExtents.x(), Math.min(halfExtents.y(), halfExtents.z()));
        return surfaceEpsilonMetres / smallest;
    }
}
