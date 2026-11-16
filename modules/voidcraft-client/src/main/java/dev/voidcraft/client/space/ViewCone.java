package dev.voidcraft.client.space;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What a camera can see of the sky, as a cone round its forward direction (Issue #40's culling).
 *
 * <p>A frustum is a pyramid; the cone that holds it is wider, so a body this says is outside is outside the
 * frustum, and a body it says is inside might be only just outside. Being conservative that way is the point: a
 * culled body is never one the player could have seen.
 *
 * @param forward the camera's look direction, a unit vector in world axes
 * @param halfAngleRadians the cone's half angle, the angle from the look direction to the frustum's far corner
 */
public record ViewCone(WorldVector forward, double halfAngleRadians) {

    public ViewCone {
        Objects.requireNonNull(forward, "forward");
        if (!(halfAngleRadians > 0.0) || halfAngleRadians > Math.PI) {
            throw new IllegalArgumentException("the half angle must be in (0, pi], got " + halfAngleRadians);
        }
    }

    /**
     * @param forward the camera's look direction
     * @param verticalFovRadians the vertical field of view
     * @param aspect the viewport's width over its height
     * @return the smallest cone about {@code forward} that holds the whole frustum
     */
    public static ViewCone of(WorldVector forward, double verticalFovRadians, double aspect) {
        double halfHeight = Math.tan(verticalFovRadians / 2.0);
        double halfAngle = Math.atan(halfHeight * Math.sqrt(1.0 + aspect * aspect));
        return new ViewCone(forward, Math.min(Math.PI, Math.max(1.0e-6, halfAngle)));
    }

    /**
     * @param direction a body's unit direction
     * @param reachRadians how far its drawing reaches from its centre, atmosphere and ring included
     * @return whether nothing of it can be in the frustum
     */
    public boolean excludes(WorldVector direction, double reachRadians) {
        double angle = Math.acos(Math.max(-1.0, Math.min(1.0, forward.dot(direction))));
        return angle > halfAngleRadians + reachRadians;
    }
}
