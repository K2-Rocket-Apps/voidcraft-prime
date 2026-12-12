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
     * How far past the unprojected corners the cone is widened: the view bob's translation, which a direction cannot
     * carry, moves the 100-unit sky shell by well under a third of a degree, and this is a degree.
     */
    public static final double CORNER_MARGIN_RADIANS = Math.toRadians(1.0);

    /**
     * The cone that holds a frustum whatever its projection does: the four corners of the picture, unprojected into
     * view space (the camera looking down {@code -Z}), each give the angle from the view axis, and the cone is the
     * widest of them plus {@link #CORNER_MARGIN_RADIANS}. A frustum is the convex hull of its corner rays and a cone
     * of half angle under a half turn is convex, so a cone that holds the four corners holds every ray between them.
     *
     * <p>This is what holds when the projection is not a plain symmetric one about the view axis: vanilla's nausea
     * spin and stretch, the hurt tilt and view bob it multiplies into the projection, and an off-axis huge-screenshot
     * tile. {@link #of} reads two scales and assumes none of that.
     *
     * @param forward the camera's look direction in world axes (the view's {@code -Z})
     * @param viewCorners the picture's corners unprojected into view space, each {@code {x, y, z}} of any length. They
     *     are view-space points, not world vectors, so they are plain numbers here and never a {@link WorldVector}
     * @return the cone, or a cone of a half turn (which culls nothing) when a corner is not in front of the camera
     */
    public static ViewCone containing(WorldVector forward, double[][] viewCorners) {
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(viewCorners, "viewCorners");
        if (viewCorners.length == 0) {
            throw new IllegalArgumentException("a frustum has corners");
        }
        double widest = 0.0;
        for (double[] corner : viewCorners) {
            if (corner.length != 3) {
                throw new IllegalArgumentException("a corner is {x, y, z}");
            }
            double length = Math.sqrt(corner[0] * corner[0] + corner[1] * corner[1] + corner[2] * corner[2]);
            if (!(length > 0.0) || !Double.isFinite(length) || !(-corner[2] > 0.0)) {
                // Not in front of the camera, or not a number: no cone narrower than everything is safe.
                return new ViewCone(forward, Math.PI);
            }
            widest = Math.max(widest, Math.acos(Math.min(1.0, -corner[2] / length)));
        }
        return new ViewCone(forward, Math.min(Math.PI, Math.max(1.0e-6, widest + CORNER_MARGIN_RADIANS)));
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
