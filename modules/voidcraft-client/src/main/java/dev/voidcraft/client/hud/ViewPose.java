package dev.voidcraft.client.hud;

import java.util.Objects;

/**
 * One view the conformal overlay is drawn into: where the eye is, which way it looks, how wide it
 * sees, and the pixel rectangle it is projected onto.
 *
 * <p>Everything is in <b>world space</b>, the frame {@code ESTIMATED_POSITION} and
 * {@code ESTIMATED_VELOCITY} are disclosed in ({@code WorldPoint}: metres east, up, south). The
 * basis is orthonormal and right-handed as the engine's camera is: {@code right = forward × up}.
 * Nothing here names an engine type, so a camera, a ship-mounted viewscreen and a weapon sight can
 * each build one — the first from the game camera, the other two through {@link #onShip} from the
 * ship frame the Valkyrien Skies adapter supplies ({@code VsClientShipTransforms}), and from nowhere
 * else.
 *
 * <p>The observer's own velocity is part of the view because a closing rate and a lead pip are
 * relative quantities: a target's disclosed velocity alone says where it is going over the ground,
 * not how fast the gap is closing. When the view cannot say how its own eye is moving,
 * {@link #observerVelocityKnown} is false, and the overlay shows neither — it never assumes the
 * observer is standing still.
 *
 * @param eyeX the eye, metres east
 * @param eyeY the eye, metres up
 * @param eyeZ the eye, metres south
 * @param rightX the view's right axis, world space, unit length
 * @param rightY the view's right axis
 * @param rightZ the view's right axis
 * @param upX the view's up axis, world space, unit length
 * @param upY the view's up axis
 * @param upZ the view's up axis
 * @param forwardX the view's forward axis, world space, unit length
 * @param forwardY the view's forward axis
 * @param forwardZ the view's forward axis
 * @param verticalFovDegrees the vertical field of view, strictly between 0 and 180
 * @param width the viewport's width in pixels, positive
 * @param height the viewport's height in pixels, positive
 * @param observerVelocityKnown whether the three velocity components below mean anything
 * @param observerVelocityX the eye's own velocity, metres per second east
 * @param observerVelocityY the eye's own velocity, metres per second up
 * @param observerVelocityZ the eye's own velocity, metres per second south
 */
public record ViewPose(
        double eyeX,
        double eyeY,
        double eyeZ,
        double rightX,
        double rightY,
        double rightZ,
        double upX,
        double upY,
        double upZ,
        double forwardX,
        double forwardY,
        double forwardZ,
        double verticalFovDegrees,
        int width,
        int height,
        boolean observerVelocityKnown,
        double observerVelocityX,
        double observerVelocityY,
        double observerVelocityZ) {

    /** How far off unit length or orthogonal a basis may be before it is refused. */
    private static final double BASIS_TOLERANCE = 1e-6;

    public ViewPose {
        requireFinite(eyeX, eyeY, eyeZ, "eye");
        requireFinite(observerVelocityX, observerVelocityY, observerVelocityZ, "observerVelocity");
        if (!(verticalFovDegrees > 0.0 && verticalFovDegrees < 180.0)) {
            throw new IllegalArgumentException("vertical fov must be in (0, 180), got " + verticalFovDegrees);
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("viewport must be positive, got " + width + "x" + height);
        }
        requireUnit(rightX, rightY, rightZ, "right");
        requireUnit(upX, upY, upZ, "up");
        requireUnit(forwardX, forwardY, forwardZ, "forward");
        if (Math.abs(dot(rightX, rightY, rightZ, upX, upY, upZ)) > BASIS_TOLERANCE
                || Math.abs(dot(rightX, rightY, rightZ, forwardX, forwardY, forwardZ)) > BASIS_TOLERANCE
                || Math.abs(dot(upX, upY, upZ, forwardX, forwardY, forwardZ)) > BASIS_TOLERANCE) {
            throw new IllegalArgumentException("the view basis must be orthogonal");
        }
        double handedness = dot(rightX, rightY, rightZ,
                forwardY * upZ - forwardZ * upY,
                forwardZ * upX - forwardX * upZ,
                forwardX * upY - forwardY * upX);
        if (handedness < 1.0 - BASIS_TOLERANCE) {
            throw new IllegalArgumentException("the view basis must be right-handed: right = forward x up");
        }
    }

    /**
     * A view from an eye along a direction, with an up hint, and no known observer velocity.
     *
     * <p>The basis is built from the two directions by Gram–Schmidt, so the up hint need only be
     * roughly up: it is made exactly perpendicular to {@code forward}.
     *
     * @param eyeX the eye, metres east
     * @param eyeY the eye, metres up
     * @param eyeZ the eye, metres south
     * @param forwardX the look direction, world space, non-zero
     * @param forwardY the look direction
     * @param forwardZ the look direction
     * @param upX an up hint, not parallel to the look direction
     * @param upY an up hint
     * @param upZ an up hint
     * @param verticalFovDegrees the vertical field of view
     * @param width the viewport's width in pixels
     * @param height the viewport's height in pixels
     * @return the view
     */
    public static ViewPose looking(
            double eyeX, double eyeY, double eyeZ,
            double forwardX, double forwardY, double forwardZ,
            double upX, double upY, double upZ,
            double verticalFovDegrees, int width, int height) {
        double forwardLength = length(forwardX, forwardY, forwardZ);
        if (!(forwardLength > 0.0) || !Double.isFinite(forwardLength)) {
            throw new IllegalArgumentException("forward must be finite and non-zero");
        }
        double fx = forwardX / forwardLength;
        double fy = forwardY / forwardLength;
        double fz = forwardZ / forwardLength;
        double along = dot(upX, upY, upZ, fx, fy, fz);
        double ux = upX - along * fx;
        double uy = upY - along * fy;
        double uz = upZ - along * fz;
        double upLength = length(ux, uy, uz);
        if (!(upLength > 1e-9) || !Double.isFinite(upLength)) {
            throw new IllegalArgumentException("up must not be parallel to forward");
        }
        ux /= upLength;
        uy /= upLength;
        uz /= upLength;
        double rx = fy * uz - fz * uy;
        double ry = fz * ux - fx * uz;
        double rz = fx * uy - fy * ux;
        return new ViewPose(eyeX, eyeY, eyeZ, rx, ry, rz, ux, uy, uz, fx, fy, fz,
                verticalFovDegrees, width, height, false, 0.0, 0.0, 0.0);
    }

    /**
     * A view fixed to a ship: an eye and a look direction in the ship's own frame, carried into world
     * space by the ship's model-to-world transform.
     *
     * <p>This is the one conversion from ship-local to world space the overlay makes, and the
     * transform it takes is the one {@code VsClientShipTransforms.renderShipToWorld} returns: a
     * rigid transform, possibly uniformly scaled, as sixteen column-major values (JOML's
     * {@code Matrix4dc.get(double[])}). Directions are carried by its rotation alone and
     * re-normalised, so a scaled ship still yields a unit basis. As the ship turns, the view turns with
     * it, and a world-fixed believed position moves across the view the opposite way — which
     * {@code ViewProjectionTest}'s rotating-ship case pins.
     *
     * @param shipToWorld the ship's model-to-world transform, column-major, sixteen values
     * @param eyeX the eye in the ship's frame
     * @param eyeY the eye in the ship's frame
     * @param eyeZ the eye in the ship's frame
     * @param forwardX the look direction in the ship's frame
     * @param forwardY the look direction in the ship's frame
     * @param forwardZ the look direction in the ship's frame
     * @param upX an up hint in the ship's frame
     * @param upY an up hint in the ship's frame
     * @param upZ an up hint in the ship's frame
     * @param verticalFovDegrees the vertical field of view
     * @param width the viewport's width in pixels
     * @param height the viewport's height in pixels
     * @return the view, in world space
     */
    public static ViewPose onShip(
            double[] shipToWorld,
            double eyeX, double eyeY, double eyeZ,
            double forwardX, double forwardY, double forwardZ,
            double upX, double upY, double upZ,
            double verticalFovDegrees, int width, int height) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        if (shipToWorld.length != 16) {
            throw new IllegalArgumentException("a 4x4 transform has sixteen values, got " + shipToWorld.length);
        }
        double[] m = shipToWorld;
        double wx = m[0] * eyeX + m[4] * eyeY + m[8] * eyeZ + m[12];
        double wy = m[1] * eyeX + m[5] * eyeY + m[9] * eyeZ + m[13];
        double wz = m[2] * eyeX + m[6] * eyeY + m[10] * eyeZ + m[14];
        double fx = m[0] * forwardX + m[4] * forwardY + m[8] * forwardZ;
        double fy = m[1] * forwardX + m[5] * forwardY + m[9] * forwardZ;
        double fz = m[2] * forwardX + m[6] * forwardY + m[10] * forwardZ;
        double ux = m[0] * upX + m[4] * upY + m[8] * upZ;
        double uy = m[1] * upX + m[5] * upY + m[9] * upZ;
        double uz = m[2] * upX + m[6] * upY + m[10] * upZ;
        return looking(wx, wy, wz, fx, fy, fz, ux, uy, uz, verticalFovDegrees, width, height);
    }

    /**
     * This view with the observer's own velocity known.
     *
     * @param velocityX metres per second east
     * @param velocityY metres per second up
     * @param velocityZ metres per second south
     * @return a copy that carries it
     */
    public ViewPose withObserverVelocity(double velocityX, double velocityY, double velocityZ) {
        return new ViewPose(eyeX, eyeY, eyeZ, rightX, rightY, rightZ, upX, upY, upZ, forwardX, forwardY, forwardZ,
                verticalFovDegrees, width, height, true, velocityX, velocityY, velocityZ);
    }

    /**
     * The distance from the eye to an image plane on which one unit of view-space offset per unit of
     * depth is this many pixels: {@code (height / 2) / tan(fov / 2)}.
     *
     * @return the focal length in pixels
     */
    public double focalPixels() {
        return height / 2.0 / Math.tan(Math.toRadians(verticalFovDegrees) / 2.0);
    }

    static double dot(double ax, double ay, double az, double bx, double by, double bz) {
        return ax * bx + ay * by + az * bz;
    }

    static double length(double x, double y, double z) {
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static void requireFinite(double x, double y, double z, String name) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }

    private static void requireUnit(double x, double y, double z, String name) {
        requireFinite(x, y, z, name);
        if (Math.abs(length(x, y, z) - 1.0) > BASIS_TOLERANCE) {
            throw new IllegalArgumentException(name + " must be unit length");
        }
    }
}
