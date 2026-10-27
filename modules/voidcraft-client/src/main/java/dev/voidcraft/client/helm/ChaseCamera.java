package dev.voidcraft.client.helm;

/**
 * Where the Helm's flight view puts the camera (task #34, ADR-0099): behind the ship and above her, looking along
 * her heading at a point ahead of her, so the pilot sees her and where she is going.
 *
 * <p>Only her heading is followed. Her pitch and roll are not: a chase camera that rolled with her would roll the
 * horizon, and the horizon is what a pilot reads her attitude against.
 *
 * <p>Angles are Minecraft's: yaw {@code 0} looks along {@code +Z} and rises clockwise seen from above, as the Helm's
 * heading does (ADR-0062); pitch is positive looking down.
 */
public final class ChaseCamera {

    /** The nearest the camera stands behind her centre, in metres. */
    public static final double MIN_DISTANCE = 24.0;
    /** The farthest, so a capital hull stays inside an ordinary render distance. */
    public static final double MAX_DISTANCE = 400.0;
    /** Its height above her centre, as a share of its distance behind her. */
    public static final double HEIGHT_SHARE = 0.35;

    private ChaseCamera() {
    }

    /**
     * The camera for one frame.
     *
     * @param centreX her centre, world x
     * @param centreY her centre, world y
     * @param centreZ her centre, world z
     * @param forwardX her bow's direction, world x
     * @param forwardY her bow's direction, world y
     * @param forwardZ her bow's direction, world z
     * @param lengthMetres her length, bow to stern
     * @return where the eye is and where it looks
     */
    public static Pose behind(double centreX, double centreY, double centreZ, double forwardX, double forwardY,
            double forwardZ, double lengthMetres) {
        double length = Double.isFinite(lengthMetres) ? Math.max(0.0, lengthMetres) : 0.0;
        return behind(centreX, centreY, centreZ, forwardX, forwardY, forwardZ, length, distanceFor(length));
    }

    /** The same look-at framing, with a collision-resolved horizontal boom length in metres (#518). */
    public static Pose behind(double centreX, double centreY, double centreZ, double forwardX, double forwardY,
            double forwardZ, double lengthMetres, double distance) {
        double horizontal = Math.hypot(forwardX, forwardZ);
        // Pointing straight up or down, she has no heading to follow: look along +Z rather than nowhere.
        double aheadX = horizontal < 1e-6 ? 0.0 : forwardX / horizontal;
        double aheadZ = horizontal < 1e-6 ? 1.0 : forwardZ / horizontal;
        double length = Double.isFinite(lengthMetres) ? Math.max(0.0, lengthMetres) : 0.0;
        double eyeX = centreX - aheadX * distance;
        double eyeY = centreY + distance * HEIGHT_SHARE;
        double eyeZ = centreZ - aheadZ * distance;
        double lookX = centreX + aheadX * length * 0.5;
        double lookZ = centreZ + aheadZ * length * 0.5;
        double dx = lookX - eyeX;
        double dy = centreY - eyeY;
        double dz = lookZ - eyeZ;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz)));
        return new Pose(eyeX, eyeY, eyeZ, yaw, pitch, distance);
    }

    /**
     * How far behind her centre the camera stands: a little more than her own length, within
     * [{@link #MIN_DISTANCE}, {@link #MAX_DISTANCE}].
     *
     * @param lengthMetres her length
     * @return metres
     */
    public static double distanceFor(double lengthMetres) {
        return Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, lengthMetres * 1.2 + 12.0));
    }

    /**
     * One frame's camera.
     *
     * @param x the eye, world x
     * @param y the eye, world y
     * @param z the eye, world z
     * @param yaw Minecraft yaw, degrees
     * @param pitch Minecraft pitch, degrees, positive looking down
     * @param distance how far behind her centre it stands, metres
     * @param roll camera-local positive-Z roll, degrees; capital chase keeps this zero
     */
    public record Pose(double x, double y, double z, float yaw, float pitch, double distance, float roll) {

        /** Existing capital cameras retain their horizon-stable pose. */
        public Pose(double x, double y, double z, float yaw, float pitch, double distance) {
            this(x, y, z, yaw, pitch, distance, 0);
        }
    }
}
