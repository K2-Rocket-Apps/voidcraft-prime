package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * Where on one {@link ShieldRegion}'s face a committed impact landed, in the ship's own
 * {@link dev.voidcraft.model.space.CoordinateSpace#MODEL} space, plus the face basis a renderer
 * needs to lay a flat, localized patch on it.
 *
 * <p>Every value here is ship-local. Nothing in this record knows where the ship is, which way it
 * is pointing, or how fast it is moving: a renderer transforms the whole anchor through the ship's
 * current transform, which is exactly why a ripple stays welded to the same physical part of a
 * hull that is translating and rotating. Computing anything here in world space would be the
 * coordinate-space mistake this type exists to make impossible.
 *
 * <p>{@code tangentU × tangentV == outward} for every region, so a renderer that winds a patch
 * {@code u} then {@code v} always faces outward without a per-region special case.
 *
 * @param region the face this anchor lies on
 * @param point the impact projected onto that face and clamped inside it, in model space
 * @param outward the face's unit outward axis on ship axes
 * @param tangentU the first unit tangent of the face
 * @param tangentV the second unit tangent, completing a right-handed basis with {@code outward}
 * @param halfExtentU half the face's size along {@code tangentU}, metres, positive
 * @param halfExtentV half the face's size along {@code tangentV}, metres, positive
 * @param rippleRadiusCapMetres the largest radius presentation may draw here, positive and
 *     strictly smaller than {@code min(halfExtentU, halfExtentV)} so a ripple stays a local
 *     disturbance on one face rather than a field that encloses the ship
 */
public record ShieldSurfaceAnchor(
        ShieldRegion region,
        ModelPoint point,
        ModelVector outward,
        ModelVector tangentU,
        ModelVector tangentV,
        double halfExtentU,
        double halfExtentV,
        double rippleRadiusCapMetres) {

    public ShieldSurfaceAnchor {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(outward, "outward");
        Objects.requireNonNull(tangentU, "tangentU");
        Objects.requireNonNull(tangentV, "tangentV");
        if (!(halfExtentU > 0.0) || !(halfExtentV > 0.0)) {
            throw new IllegalArgumentException(
                    "face half-extents must be positive, got " + halfExtentU + " and "
                            + halfExtentV);
        }
        if (!(rippleRadiusCapMetres > 0.0)
                || rippleRadiusCapMetres >= Math.min(halfExtentU, halfExtentV)) {
            throw new IllegalArgumentException(
                    "ripple radius cap " + rippleRadiusCapMetres
                            + " must be positive and smaller than the face half-extent "
                            + Math.min(halfExtentU, halfExtentV));
        }
    }
}
