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
 * <p><b>Why a ripple near an edge shrinks rather than moves</b> (Issue #176, revised). A ripple
 * centred at an edge anchor at full radius would hang past the face onto the neighbouring region's
 * box, and {@link ShieldSurfaceAnchor} bounds a ripple's extent only <i>from its anchor</i>. Issue
 * #176 kept it on the face by clamping the anchor inward by the whole ripple cap, which moved an edge
 * hit up to six metres toward the middle of the face — far enough that the ripple visibly did not
 * line up with the crater the same hit dug. The anchor now stays where the hit landed (inside a
 * small {@link #MIN_EDGE_RADIUS_METRES} margin), and the anchor's own cap is cut to its distance
 * from the nearest edge, so a full-radius ripple still never leaves the face.
 *
 * <p><b>Why the anchor sits just off the struck surface rather than on the field box face.</b> The
 * field box is fitted {@value ShieldFieldGeometry#FIELD_STANDOFF_METRES} m beyond the hull's
 * furthest block on every axis, so on a face with anything standing proud of it (a mount, an
 * emitter) the box face floats two or three metres off the plating. A ripple drawn there reads as
 * floating in mid-air beside the breach, and from any oblique angle it appears metres away from the
 * crater. The anchor's depth is the impact's own depth plus {@link #SURFACE_STANDOFF_METRES}, capped
 * at the box face, so the effect hugs the part of the hull that was struck. Classification is
 * unaffected: this is where presentation draws, not which region the server chose.
 */
public final class ShieldImpactSurface {

    /**
     * How far outside the impact point, along the face's outward axis, the anchor sits: enough to
     * clear the struck block (a ray is anchored at a struck cell's centre, half a metre inside its
     * face), close enough to read as on the hull.
     */
    public static final double SURFACE_STANDOFF_METRES = 0.75;

    /**
     * The smallest ripple cap an anchor near a face edge is cut to, and so the margin an anchor is
     * kept inside the face by. Never more than the tuned cap itself.
     */
    public static final double MIN_EDGE_RADIUS_METRES = 0.75;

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
        double margin = Math.min(cap, MIN_EDGE_RADIUS_METRES);
        ModelVector offset = localImpact.minus(geometry.origin());
        double alongU = clamp(offset.dot(tangentU), halfU - margin);
        double alongV = clamp(offset.dot(tangentV), halfV - margin);
        // The cap this anchor may use: the tuned one, cut to the distance to the nearest edge so a
        // full-radius ripple from here stays on this face. Never below the margin, because the
        // anchor was clamped inside it; never above the tuned cap, so the anchor invariant holds.
        double localCap = Math.max(margin,
                Math.min(cap, Math.min(halfU - Math.abs(alongU), halfV - Math.abs(alongV))));
        double depth = Math.max(-halfNormal,
                Math.min(halfNormal, offset.dot(outward) + SURFACE_STANDOFF_METRES));
        ModelPoint point = geometry.origin()
                .plus(outward.scaled(depth))
                .plus(tangentU.scaled(alongU))
                .plus(tangentV.scaled(alongV));
        return new ShieldSurfaceAnchor(
                region, point, outward, tangentU, tangentV, halfU, halfV, localCap);
    }

    /**
     * The anchor at the exact centre of a region's face, on the field box face itself.
     *
     * <p>The honest fallback for a committed impact that carries no ship-local point — a caller
     * that resolved energy without ever classifying a position. Presentation still shows the right
     * face; it simply cannot show where on it, and drawing at the centre says that rather than
     * inventing a location. With no impact depth to hug, the anchor stays on the box face.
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
            case PORT -> new ModelVector(0, 1, 0);
            case STARBOARD -> new ModelVector(0, 0, 1);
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
            case PORT -> new ModelVector(0, 0, 1);
            case STARBOARD -> new ModelVector(0, 1, 0);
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
