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
 * <p>Inside the field means inside the bubble: the ellipsoid {@link ShieldBubbleShape#around} fits
 * round the field box, which is the shape clients draw. A ship standing anywhere inside it, including
 * the band between the hull and the bubble's skin (up to about 190 m off the bow of a 520 m capital
 * hull), fires from inside the shield, and its shots reach the hull without meeting it. There is no
 * second, invisible collision surface at the field box: what a player sees as the shield is where the
 * shield is.</p>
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
        if (!strictlyExterior(envelope, geometry.surfaceEpsilonMetres(), localOrigin)
                || !envelope.contains(localImpact)) {
            return ShieldResult.of(Optional.empty());
        }
        Optional<double[]> span = envelope.segmentSpan(localOrigin, localImpact);
        if (span.isEmpty()) {
            return ShieldResult.of(Optional.empty());
        }
        double t = span.orElseThrow()[0];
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

    private static ModelPoint interpolate(ModelPoint from, ModelPoint to, double fraction) {
        return new ModelPoint(
                from.x() + (to.x() - from.x()) * fraction,
                from.y() + (to.y() - from.y()) * fraction,
                from.z() + (to.z() - from.z()) * fraction);
    }
}
