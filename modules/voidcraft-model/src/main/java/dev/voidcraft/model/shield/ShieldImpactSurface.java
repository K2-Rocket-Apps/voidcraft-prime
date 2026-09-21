package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * Turns a committed impact's ship-local point into the {@link ShieldSurfaceAnchor} presentation
 * draws on, using the same {@link ShieldFieldGeometry} {@link ShieldClassifier} already selected
 * the region with.
 *
 * <p>Pure, bounded arithmetic on ship axes — one projection, two clamps, and a face basis lookup.
 * It samples no block, intersects no mesh, and never touches world space, exactly like the
 * classifier it mirrors. Reusing the classifier's own geometry is deliberate: an anchor computed
 * against a different box could sit on a face the server did not choose, which is the one way a
 * "correct region" guarantee silently stops being true.
 *
 * <p><b>Why the impact is clamped rather than refused.</b> A region is selected by the dominant
 * normalised axis, so a hit classified {@code FORWARD} can legitimately land beyond the forward
 * face's own rectangle — a glancing shot near an edge, or an exterior point the geometry's
 * {@link ShieldOutsidePolicy#CLASSIFY} rule admitted. Clamping puts the ripple at the nearest real
 * point of the face the server actually chose; refusing would drop the feedback for a hit that
 * genuinely happened.
 *
 * <p><b>Why the clamp bound is the half-extent minus the cap, not the half-extent itself</b>
 * (Issue #176). {@link ShieldSurfaceAnchor} bounds a ripple's extent only <i>from its anchor</i>;
 * it says nothing about where the anchor sits. An anchor clamped all the way to the face edge
 * would let a full-cap ripple centred there hang up to {@code cap} metres past the face, onto the
 * neighbouring region's box. Shrinking the clamp range by the cap on each tangent keeps the
 * anchor far enough from the edge that a ripple at full radius never leaves the face it was drawn
 * on.
 */
public final class ShieldImpactSurface {

    private ShieldImpactSurface() {
    }

    /**
     * The face anchor for one committed impact.
     *
     * @param geometry the field box the impact was classified against
     * @param region the region the server selected
     * @param localImpact the impact point in the ship's model space
     * @param tuning the presentation bounds the ripple radius cap comes from
     * @return the clamped anchor and its face basis
     */
    public static ShieldSurfaceAnchor anchor(
            ShieldFieldGeometry geometry,
            ShieldRegion region,
            ModelPoint localImpact,
            ShieldFeedbackTuning tuning) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(tuning, "tuning");
        ModelVector outward = region.outwardAxis();
        ModelVector tangentU = tangentU(region);
        ModelVector tangentV = tangentV(region);
        double halfNormal = extentAlong(geometry.halfExtents(), outward);
        double halfU = extentAlong(geometry.halfExtents(), tangentU);
        double halfV = extentAlong(geometry.halfExtents(), tangentV);
        double cap = rippleRadiusCap(halfU, halfV, tuning);
        ModelVector offset = localImpact.minus(geometry.origin());
        double alongU = clamp(offset.dot(tangentU), halfU - cap);
        double alongV = clamp(offset.dot(tangentV), halfV - cap);
        ModelPoint point = geometry.origin()
                .plus(outward.scaled(halfNormal))
                .plus(tangentU.scaled(alongU))
                .plus(tangentV.scaled(alongV));
        return new ShieldSurfaceAnchor(
                region, point, outward, tangentU, tangentV, halfU, halfV, cap);
    }

    /**
     * The anchor at the exact centre of a region's face.
     *
     * <p>The honest fallback for a committed impact that carries no ship-local point — a caller
     * that resolved energy without ever classifying a position. Presentation still shows the right
     * face; it simply cannot show where on it, and drawing at the centre says that rather than
     * inventing a location.
     *
     * @param geometry the field box
     * @param region the region
     * @param tuning the presentation bounds the ripple radius cap comes from
     * @return the face-centre anchor
     */
    public static ShieldSurfaceAnchor faceCentre(
            ShieldFieldGeometry geometry, ShieldRegion region, ShieldFeedbackTuning tuning) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(region, "region");
        return anchor(geometry, region, centreOfFace(geometry, region), tuning);
    }

    /**
     * The first unit tangent of a region's face.
     *
     * @param region the face
     * @return a unit vector on ship axes, perpendicular to the face's outward axis
     */
    public static ModelVector tangentU(ShieldRegion region) {
        Objects.requireNonNull(region, "region");
        return switch (region) {
            case FORWARD -> new ModelVector(1, 0, 0);
            case AFT -> new ModelVector(-1, 0, 0);
            case PORT -> new ModelVector(0, 0, 1);
            case STARBOARD -> new ModelVector(0, 1, 0);
            case DORSAL -> new ModelVector(0, 0, 1);
            case VENTRAL -> new ModelVector(1, 0, 0);
        };
    }

    /**
     * The second unit tangent of a region's face, completing a right-handed basis.
     *
     * @param region the face
     * @return a unit vector on ship axes with {@code tangentU × tangentV == outwardAxis}
     */
    public static ModelVector tangentV(ShieldRegion region) {
        Objects.requireNonNull(region, "region");
        return switch (region) {
            case FORWARD -> new ModelVector(0, 1, 0);
            case AFT -> new ModelVector(0, 1, 0);
            case PORT -> new ModelVector(0, 1, 0);
            case STARBOARD -> new ModelVector(0, 0, 1);
            case DORSAL -> new ModelVector(1, 0, 0);
            case VENTRAL -> new ModelVector(0, 0, 1);
        };
    }

    private static ModelPoint centreOfFace(ShieldFieldGeometry geometry, ShieldRegion region) {
        ModelVector outward = region.outwardAxis();
        return geometry.origin().plus(
                outward.scaled(extentAlong(geometry.halfExtents(), outward)));
    }

    private static double rippleRadiusCap(
            double halfU, double halfV, ShieldFeedbackTuning tuning) {
        // The fraction is already strictly below the face half-extent, because
        // ShieldFeedbackTuning refuses a cap fraction of 1000 permille or more. The absolute
        // ceiling can only lower it further, so the ShieldSurfaceAnchor invariant holds by
        // construction rather than by a clamp that hides a bad tuning value.
        double smaller = Math.min(halfU, halfV);
        double fraction = smaller * tuning.rippleCapFractionPermille() / 1000.0;
        return Math.min(fraction, tuning.maxRippleRadiusMetres());
    }

    /**
     * The half-extent along one signed unit axis. The axis is one of {@code ±X}, {@code ±Y},
     * {@code ±Z}, so this is a selection, not a projection of an arbitrary direction.
     */
    private static double extentAlong(ModelVector halfExtents, ModelVector axis) {
        return Math.abs(axis.x()) * halfExtents.x()
                + Math.abs(axis.y()) * halfExtents.y()
                + Math.abs(axis.z()) * halfExtents.z();
    }

    private static double clamp(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }
}
