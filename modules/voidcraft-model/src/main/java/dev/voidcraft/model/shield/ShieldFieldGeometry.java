package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.BlockRegion;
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

    /**
     * Clearance added beyond a fitted hull's own extent on every axis, in metres. Issue #109: the
     * value {@code DevFixtureRig} and {@code CascadeHarness} both fitted their field boxes with
     * before this arithmetic moved here.
     */
    public static final double FIELD_STANDOFF_METRES = 1.5;

    /**
     * Floor under any half-extent {@link #fittedTo} derives, in metres, so a hull smaller than this
     * still gets a usable field box rather than one that hugs the hull.
     */
    public static final double MIN_FIELD_HALF_EXTENT_METRES = 2.0;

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
     * Fits a field box to a ship's own block extent, keeping every field of {@code base} except the
     * centre and half-extents.
     *
     * <p>Issue #109: {@code standard()} pins its box to the model origin, but a ship's block
     * coordinates are rarely anywhere near it — Valkyrien Skies places a ship's model (shipyard)
     * coordinates wherever the hull happened to be built, which for a hull built from a placed
     * structure is typically far into positive space. Left unfitted, an impact normalises against a
     * box the ship is not centred in and can classify on the wrong face entirely. This is the single
     * shared implementation of the fitting arithmetic {@code DevFixtureRig} and {@code
     * CascadeHarness} each carried a private copy of, and what {@code ShieldSystem} now calls
     * automatically when a bank is first created for a ship and whenever its hull's extent changes,
     * so no caller has to remember to fit one.
     *
     * <p>Block cells are unit cubes indexed by their minimum corner, so the hull spans {@code [min,
     * max + 1)} on each axis and its centre sits half a block past the midpoint of the indices.
     * Getting that wrong would offset every classification, and every Issue #150 ripple, by half a
     * metre on every axis.
     *
     * @param extent the ship-local block extent, e.g. from {@code ShipBlockPort.extentOf}
     * @param base supplies every field except origin and half-extents; ordinarily {@link #standard()}
     * @return a geometry centred on the hull, with {@link #FIELD_STANDOFF_METRES} of clearance beyond
     *     it on every axis and never narrower than {@link #MIN_FIELD_HALF_EXTENT_METRES}
     */
    public static ShieldFieldGeometry fittedTo(BlockRegion extent, ShieldFieldGeometry base) {
        Objects.requireNonNull(extent, "extent");
        Objects.requireNonNull(base, "base");
        ModelPoint centre = new ModelPoint(
                (extent.min().x() + extent.max().x() + 1) / 2.0,
                (extent.min().y() + extent.max().y() + 1) / 2.0,
                (extent.min().z() + extent.max().z() + 1) / 2.0);
        ModelVector halfExtents = new ModelVector(
                Math.max(MIN_FIELD_HALF_EXTENT_METRES,
                        (extent.max().x() - extent.min().x() + 1) / 2.0 + FIELD_STANDOFF_METRES),
                Math.max(MIN_FIELD_HALF_EXTENT_METRES,
                        (extent.max().y() - extent.min().y() + 1) / 2.0 + FIELD_STANDOFF_METRES),
                Math.max(MIN_FIELD_HALF_EXTENT_METRES,
                        (extent.max().z() - extent.min().z() + 1) / 2.0 + FIELD_STANDOFF_METRES));
        return new ShieldFieldGeometry(
                centre,
                halfExtents,
                base.surfaceEpsilonMetres(),
                base.maxNormalizedDistance(),
                base.interiorPolicy(),
                base.outsidePolicy(),
                base.tieOrder());
    }

    /**
     * How far a ship-local point is from the field box, in metres: zero anywhere inside it or on its
     * surface, otherwise the straight-line distance to the nearest point of the box.
     *
     * <p>The measure a viewer's interest in a ship's field is taken in. A hull's own length is the
     * wrong ruler for it: a crew member standing at one end of a 523 m hull is 380 m from an impact
     * on her far end and is plainly inside her field.
     *
     * @param point a point in the same model space as {@link #origin}
     * @return the distance to the box, never negative
     */
    public double distanceFromBox(ModelPoint point) {
        Objects.requireNonNull(point, "point");
        double dx = Math.max(0.0, Math.abs(point.x() - origin.x()) - halfExtents.x());
        double dy = Math.max(0.0, Math.abs(point.y() - origin.y()) - halfExtents.y());
        double dz = Math.max(0.0, Math.abs(point.z() - origin.z()) - halfExtents.z());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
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
