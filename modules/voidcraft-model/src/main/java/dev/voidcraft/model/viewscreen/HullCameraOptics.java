package dev.voidcraft.model.viewscreen;

/**
 * The hull camera's optics, shared by the server's framing check and the client's exterior pass so the
 * two agree about what a camera can see (ADR-0078 D6).
 */
public final class HullCameraOptics {

    /** The unzoomed vertical field of view, in degrees: the one the exterior pass projects with. */
    public static final double VERTICAL_FOV_DEGREES = 70.0;

    /** The picture's width over its height: the 512×288 render target's. */
    public static final double ASPECT = 16.0 / 9.0;

    /**
     * How far outside its block's face the camera's eye sits, in metres: just clear of the face, so the
     * block itself is behind the near plane.
     */
    public static final double EYE_OFFSET_METRES = 0.51;

    private HullCameraOptics() {
    }

    /**
     * The unzoomed horizontal field of view, in degrees.
     *
     * @return the full horizontal angle
     */
    public static double horizontalFovDegrees() {
        return Math.toDegrees(2.0 * Math.atan(Math.tan(Math.toRadians(VERTICAL_FOV_DEGREES) / 2.0) * ASPECT));
    }
}
