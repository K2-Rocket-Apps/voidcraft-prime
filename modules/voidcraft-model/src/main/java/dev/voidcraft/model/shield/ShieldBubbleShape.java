package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * A ship's shield bubble: the ellipsoid around its hull that a shot meets and that a client draws
 * lighting up (ADR-0063 D10), in ship-local space.
 *
 * <p>It is fitted to the ship's field box — the same box every hit is classified against — by
 * scaling the box's half-extents evenly until every corner of the hull inside it is enclosed, so no
 * block pokes through the bubble and its proportions follow the hull's: long for a long ship, flat
 * for a flat one. The server uses it to decide where a shot meets the field
 * ({@link #segmentSpan}); the client uses the same record, fitted to the same extent, to decide
 * where to draw it. That is what puts the glow where the beam stops.
 *
 * <p>Positions across the shell are compared as <em>fractions of the way round it</em>: the angle
 * between two points' directions from the centre, once each axis is scaled by its radius, over
 * {@code pi}. So a hit that spreads a quarter of the way round lights the same share of a gunboat's
 * bubble as of a warship's.
 *
 * @param centre the bubble's centre, ship-local
 * @param radii its three radii, metres
 */
public record ShieldBubbleShape(ModelPoint centre, ModelVector radii) {

    /**
     * The most the bubble is scaled beyond the field box: {@code sqrt(3)}, which encloses a box's
     * corners whatever its proportions.
     */
    public static final double MAX_GROWTH = Math.sqrt(3.0);

    public ShieldBubbleShape {
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(radii, "radii");
        if (!(radii.x() > 0.0 && radii.y() > 0.0 && radii.z() > 0.0)
                || !Double.isFinite(radii.x() + radii.y() + radii.z())) {
            throw new IllegalArgumentException("radii must be finite and positive, got " + radii);
        }
    }

    /**
     * The bubble around a fitted field box.
     *
     * @param field the field box, fitted to the hull with {@link ShieldFieldGeometry#FIELD_STANDOFF_METRES}
     *     of clearance
     * @return the bubble
     */
    public static ShieldBubbleShape around(ShieldFieldGeometry field) {
        Objects.requireNonNull(field, "field");
        ModelVector half = field.halfExtents();
        double standoff = ShieldFieldGeometry.FIELD_STANDOFF_METRES;
        // The hull's corner, as a share of each half-extent: the bubble grows until it is inside.
        double x = Math.max(0.0, half.x() - standoff) / half.x();
        double y = Math.max(0.0, half.y() - standoff) / half.y();
        double z = Math.max(0.0, half.z() - standoff) / half.z();
        double growth = Math.min(MAX_GROWTH, Math.max(1.0, Math.sqrt(x * x + y * y + z * z)));
        return new ShieldBubbleShape(field.origin(),
                new ModelVector(half.x() * growth, half.y() * growth, half.z() * growth));
    }

    /**
     * The point on the bubble in a direction from its centre, given in the bubble's scaled space.
     * A shell mesh is laid out by passing the points of a cube's faces.
     *
     * @param scaledX a direction's x, each axis in units of its radius
     * @param scaledY its y
     * @param scaledZ its z
     * @return the point on the bubble, ship-local
     */
    public ModelPoint surface(double scaledX, double scaledY, double scaledZ) {
        double length = Math.sqrt(scaledX * scaledX + scaledY * scaledY + scaledZ * scaledZ);
        if (!(length > 0.0)) {
            throw new IllegalArgumentException("a direction must not be zero");
        }
        return new ModelPoint(centre.x() + radii.x() * scaledX / length, centre.y() + radii.y() * scaledY / length,
                centre.z() + radii.z() * scaledZ / length);
    }

    /**
     * Where a point lies on the bubble: moved along its direction from the centre until it is on it.
     * An impact anchor sits just off the hull; this is where the same hit lights the bubble.
     *
     * @param point a ship-local point, not the centre
     * @return the bubble point in that direction
     */
    public ModelPoint project(ModelPoint point) {
        Objects.requireNonNull(point, "point");
        return surface((point.x() - centre.x()) / radii.x(), (point.y() - centre.y()) / radii.y(),
                (point.z() - centre.z()) / radii.z());
    }

    /**
     * Where a hit met the bubble, from the anchor the server committed for it.
     *
     * <p>An impact anchor keeps the struck point's position across its face and stands it on the
     * field box's face plane ({@link ShieldImpactSurface#anchor}). The bubble point with the same
     * position across the face, on the face's own side, is where the shot actually met the bubble:
     * the server struck it just inside the bubble on the shot's path, and the anchor moved it only
     * along the face's normal. Only an anchor the face clamped — a hit near a corner of the bubble —
     * comes back a little way in from the corner.
     *
     * @param anchor the committed anchor's point, ship-local
     * @param region the face it is on
     * @return the point on the bubble
     */
    public ModelPoint impactPoint(ModelPoint anchor, ShieldRegion region) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(region, "region");
        ModelVector axis = region.outwardAxis();
        double ox = (anchor.x() - centre.x()) / radii.x();
        double oy = (anchor.y() - centre.y()) / radii.y();
        double oz = (anchor.z() - centre.z()) / radii.z();
        double dx = axis.x() / radii.x();
        double dy = axis.y() / radii.y();
        double dz = axis.z() / radii.z();
        double a = dx * dx + dy * dy + dz * dz;
        double b = 2.0 * (ox * dx + oy * dy + oz * dz);
        double c = ox * ox + oy * oy + oz * oz - 1.0;
        double discriminant = b * b - 4.0 * a * c;
        if (discriminant < 0.0) {
            // Beside the bubble altogether, which a committed anchor never is: the nearest bubble
            // point in its direction instead.
            return project(anchor);
        }
        double t = (-b + Math.sqrt(discriminant)) / (2.0 * a);
        return new ModelPoint(anchor.x() + axis.x() * t, anchor.y() + axis.y() * t, anchor.z() + axis.z() * t);
    }

    /**
     * The unit direction of a point from the centre, once each axis is scaled by its radius: the
     * space in which "the way round the bubble" is measured.
     *
     * @param point a ship-local point
     * @return the unit direction, or the forward axis for the centre itself
     */
    public ModelVector direction(ModelPoint point) {
        double x = (point.x() - centre.x()) / radii.x();
        double y = (point.y() - centre.y()) / radii.y();
        double z = (point.z() - centre.z()) / radii.z();
        double length = Math.sqrt(x * x + y * y + z * z);
        return length <= 0.0 ? new ModelVector(0.0, 0.0, 1.0)
                : new ModelVector(x / length, y / length, z / length);
    }

    /**
     * How far round the bubble one point is from another.
     *
     * @param from a direction from {@link #direction}
     * @param to another
     * @return 0 at the same place, 1 directly opposite
     */
    public static double fractionBetween(ModelVector from, ModelVector to) {
        double dot = from.x() * to.x() + from.y() * to.y() + from.z() * to.z();
        return Math.acos(Math.max(-1.0, Math.min(1.0, dot))) / Math.PI;
    }

    /**
     * The bubble's outward normal at a point on it.
     *
     * @param onShell a point on the bubble
     * @return the unit outward normal
     */
    public ModelVector normal(ModelPoint onShell) {
        double x = (onShell.x() - centre.x()) / (radii.x() * radii.x());
        double y = (onShell.y() - centre.y()) / (radii.y() * radii.y());
        double z = (onShell.z() - centre.z()) / (radii.z() * radii.z());
        double length = Math.sqrt(x * x + y * y + z * z);
        return length <= 0.0 ? new ModelVector(0.0, 1.0, 0.0) : new ModelVector(x / length, y / length, z / length);
    }

    /**
     * Whether a point is inside the bubble.
     *
     * @param point a ship-local point
     * @return true inside or on it
     */
    public boolean contains(ModelPoint point) {
        double x = (point.x() - centre.x()) / radii.x();
        double y = (point.y() - centre.y()) / radii.y();
        double z = (point.z() - centre.z()) / radii.z();
        return x * x + y * y + z * z <= 1.0;
    }

    /**
     * The nearest point on the ellipsoid to a point outside it. A blast can reach the shield
     * without its source or any affected hull block entering the bubble; the shortest distance
     * to this point, rather than a ray toward the centre, decides whether its radius reaches it.
     */
    public Optional<ModelPoint> nearestSurfaceFromExterior(ModelPoint exterior) {
        Objects.requireNonNull(exterior, "exterior");
        if (contains(exterior)) {
            return Optional.empty();
        }
        double[] delta = {exterior.x() - centre.x(), exterior.y() - centre.y(), exterior.z() - centre.z()};
        double[] squaredRadii = {radii.x() * radii.x(), radii.y() * radii.y(), radii.z() * radii.z()};
        // For an external point the Lagrange multiplier is non-negative. The constraint is
        // monotone in it, so a fixed bisection gives a bounded, stable answer for long hulls too.
        double low = 0.0;
        double high = 1.0;
        while (surfaceConstraint(delta, squaredRadii, high) > 1.0) {
            high *= 2.0;
        }
        for (int i = 0; i < 60; i++) {
            double middle = (low + high) * 0.5;
            if (surfaceConstraint(delta, squaredRadii, middle) > 1.0) {
                low = middle;
            } else {
                high = middle;
            }
        }
        double x = squaredRadii[0] * delta[0] / (high + squaredRadii[0]);
        double y = squaredRadii[1] * delta[1] / (high + squaredRadii[1]);
        double z = squaredRadii[2] * delta[2] / (high + squaredRadii[2]);
        return Optional.of(new ModelPoint(centre.x() + x, centre.y() + y, centre.z() + z));
    }

    private static double surfaceConstraint(double[] delta, double[] squaredRadii, double multiplier) {
        double sum = 0.0;
        for (int i = 0; i < 3; i++) {
            double denominator = multiplier + squaredRadii[i];
            sum += squaredRadii[i] * delta[i] * delta[i] / (denominator * denominator);
        }
        return sum;
    }

    /**
     * Where a ship-local segment enters and leaves the bubble.
     *
     * @param from the segment start
     * @param to the segment end
     * @return {@code [entry, exit]}, the segment parameters clamped to {@code [0, 1]}, with entry
     *     {@code 0} when the segment starts inside; empty when it misses the bubble
     */
    public Optional<double[]> segmentSpan(ModelPoint from, ModelPoint to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        // In the scaled space the bubble is the unit sphere: |o + t d|^2 = 1.
        double ox = (from.x() - centre.x()) / radii.x();
        double oy = (from.y() - centre.y()) / radii.y();
        double oz = (from.z() - centre.z()) / radii.z();
        double dx = (to.x() - from.x()) / radii.x();
        double dy = (to.y() - from.y()) / radii.y();
        double dz = (to.z() - from.z()) / radii.z();
        double a = dx * dx + dy * dy + dz * dz;
        double b = 2.0 * (ox * dx + oy * dy + oz * dz);
        double c = ox * ox + oy * oy + oz * oz - 1.0;
        if (a <= 0.0) {
            return c <= 0.0 ? Optional.of(new double[] {0.0, 1.0}) : Optional.empty();
        }
        // Solve around the segment point closest to the bubble centre instead of forming b² - 4ac.
        // The latter cancels almost completely for a distant source aimed at a nearby field face,
        // which visibly shifted the entry anchor at million-metre blast distances.
        double centreProjection = -b / (2.0 * a);
        double closestSquare = Math.fma(centreProjection, b,
                Math.fma(centreProjection * centreProjection, a, c));
        if (closestSquare > 0.0) {
            return Optional.empty();
        }
        double offset = Math.sqrt(Math.max(0.0, -closestSquare / a));
        double near = centreProjection - offset;
        double far = centreProjection + offset;
        if (far < 0.0 || near > 1.0) {
            return Optional.empty();
        }
        return Optional.of(new double[] {Math.max(0.0, near), Math.min(1.0, far)});
    }
}
