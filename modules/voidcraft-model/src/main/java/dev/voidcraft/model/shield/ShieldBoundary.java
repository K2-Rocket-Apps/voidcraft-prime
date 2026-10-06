package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Geometric ingress rule for a shield field.
 *
 * <p>A primary interaction is intercepted only when its origin is strictly outside the active
 * field and its segment reaches the field's surface. The returned classification is anchored at
 * that surface entry, not at the eventual hull impact. Origins inside the field return empty so
 * internal hazards and secondary explosions bypass the shield without a source-specific
 * exception.</p>
 *
 * <p>Inside the field means inside the bubble <em>and</em> inside the field box. The bubble is the
 * box scaled until it encloses the box's corners, so along each axis it reaches up to
 * {@code sqrt(3) - 1} of the box's half-extent past the box's face: about 190 m beyond the bow of a
 * 520 m capital hull. A ship standing in that band is still outside the hull, and its fire is not
 * an internal hazard: its segment is intercepted where it enters the field box instead, the same
 * face {@link ShieldClassifier} would charge a hit there to.</p>
 *
 * <p>The segment is transformed once into ship-local model space and intersected against the
 * shield bubble derived from the field geometry. This is the same envelope beams collide with and
 * clients render, while {@link ShieldClassifier} still maps the entry to one of the field box's
 * six authoritative regions. It is bounded constant-time arithmetic: no hull lookup, ray walk,
 * or mesh test is required, and an origin may be arbitrarily far from the field.</p>
 */
public final class ShieldBoundary {

    private ShieldBoundary() {
    }

    /**
     * Finds the field-face entry for an outside-originating interaction.
     *
     * @param geometry active field geometry in ship-local model space
     * @param frame the target ship's bound frame
     * @param origin world-space source or blast origin
     * @param impact world-space damaging point on or within the target envelope
     * @return the entry-face classification, empty when the origin is inside the field or the segment
     *     does not cross inward, or a named invalid-impact refusal for a non-unit frame
     */
    public static ShieldResult<Optional<ShieldClassification>> externalCrossing(
            ShieldFieldGeometry geometry,
            ShipFrame frame,
            WorldPoint origin,
            WorldPoint impact) {
        return externalCrossing(geometry, frame, origin, impact, false);
    }

    /**
     * Applies the source's interior rule. A primed TNT detonation already inside the visible
     * bubble bypasses its shell, including the band outside the fitted field box. Weapon origins
     * retain the default field-box rule above.
     */
    public static ShieldResult<Optional<ShieldClassification>> externalCrossing(
            ShieldFieldGeometry geometry,
            ShipFrame frame,
            WorldPoint origin,
            WorldPoint impact,
            boolean visibleBubbleInteriorBypasses) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(impact, "impact");
        if (!frame.isUnitScale()) {
            return ShieldResult.unavailable(ShieldFaultCode.INVALID_IMPACT);
        }
        ModelPoint localOrigin = frame.toModel(origin);
        ModelPoint localImpact = frame.toModel(impact);
        ShieldBubbleShape envelope = ShieldBubbleShape.around(geometry);
        if (visibleBubbleInteriorBypasses && envelope.contains(localOrigin)) {
            return ShieldResult.of(Optional.empty());
        }
        double t;
        if (strictlyExterior(envelope, geometry.surfaceEpsilonMetres(), localOrigin)) {
            if (!envelope.contains(localImpact)) {
                return ShieldResult.of(Optional.empty());
            }
            Optional<double[]> span = envelope.segmentSpan(localOrigin, localImpact);
            if (span.isEmpty()) {
                return ShieldResult.of(Optional.empty());
            }
            t = span.orElseThrow()[0];
        } else if (outsideBox(geometry, localOrigin, geometry.surfaceEpsilonMetres())) {
            if (outsideBox(geometry, localImpact, geometry.surfaceEpsilonMetres())) {
                return ShieldResult.of(Optional.empty());
            }
            t = boxEntry(geometry, localOrigin, localImpact);
        } else {
            return ShieldResult.of(Optional.empty());
        }
        if (!(t > 0.0) || t > 1.0) {
            return ShieldResult.of(Optional.empty());
        }
        ModelPoint localEntry = interpolate(localOrigin, localImpact, t);
        WorldVector incoming = impact.minus(origin);
        ShieldResult<ShieldClassification> classification = ShieldClassifier.classify(
                geometry, frame, frame.toWorld(localEntry), Optional.of(incoming), Optional.empty());
        if (!classification.isAvailable()) {
            return ShieldResult.unavailable(classification.fault().orElseThrow());
        }
        return ShieldResult.of(Optional.of(classification.orElseThrow()));
    }

    private static boolean strictlyExterior(
            ShieldBubbleShape envelope, double surfaceEpsilonMetres, ModelPoint point) {
        double x = (point.x() - envelope.centre().x()) / envelope.radii().x();
        double y = (point.y() - envelope.centre().y()) / envelope.radii().y();
        double z = (point.z() - envelope.centre().z()) / envelope.radii().z();
        double normalisedSurfaceBand = surfaceEpsilonMetres
                / Math.min(envelope.radii().x(), Math.min(envelope.radii().y(), envelope.radii().z()));
        return x * x + y * y + z * z > (1.0 + normalisedSurfaceBand) * (1.0 + normalisedSurfaceBand);
    }

    /** Whether a point lies more than {@code epsilon} past any face of the field box. */
    private static boolean outsideBox(ShieldFieldGeometry geometry, ModelPoint point, double epsilon) {
        return Math.abs(point.x() - geometry.origin().x()) > geometry.halfExtents().x() + epsilon
                || Math.abs(point.y() - geometry.origin().y()) > geometry.halfExtents().y() + epsilon
                || Math.abs(point.z() - geometry.origin().z()) > geometry.halfExtents().z() + epsilon;
    }

    /**
     * Where a segment from outside the field box enters it: the slab test, one axis at a time.
     *
     * @return the segment parameter of the entry, or {@code NaN} when the segment misses the box
     */
    private static double boxEntry(ShieldFieldGeometry geometry, ModelPoint from, ModelPoint to) {
        double[] start = {from.x() - geometry.origin().x(), from.y() - geometry.origin().y(),
            from.z() - geometry.origin().z()};
        double[] delta = {to.x() - from.x(), to.y() - from.y(), to.z() - from.z()};
        double[] half = {geometry.halfExtents().x(), geometry.halfExtents().y(), geometry.halfExtents().z()};
        double enter = 0.0;
        double leave = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            if (delta[axis] == 0.0) {
                if (Math.abs(start[axis]) > half[axis]) {
                    return Double.NaN;
                }
                continue;
            }
            double near = (-half[axis] - start[axis]) / delta[axis];
            double far = (half[axis] - start[axis]) / delta[axis];
            enter = Math.max(enter, Math.min(near, far));
            leave = Math.min(leave, Math.max(near, far));
        }
        return enter <= leave ? enter : Double.NaN;
    }

    private static ModelPoint interpolate(ModelPoint from, ModelPoint to, double fraction) {
        return new ModelPoint(
                from.x() + (to.x() - from.x()) * fraction,
                from.y() + (to.y() - from.y()) * fraction,
                from.z() + (to.z() - from.z()) * fraction);
    }
}
