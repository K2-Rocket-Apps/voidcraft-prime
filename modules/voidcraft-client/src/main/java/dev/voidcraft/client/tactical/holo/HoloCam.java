package dev.voidcraft.client.tactical.holo;

/**
 * The camera the Tactical holo console's 3D scenes are projected with (ADR-0135 Amendment 3): an orbit about a
 * point, or an eye looking out, onto a rectangle of GUI pixels.
 *
 * <p>The scene's axes are the world's and the ship's: {@code +Y} up, and looking along {@code +Z} puts {@code +X} on
 * the left, as in the game (facing south, east is to the left). Nothing here names a Minecraft type, so the projection
 * every page shares is tested without a client.
 */
public final class HoloCam {

    private final double cosYaw;
    private final double sinYaw;
    private final double cosPitch;
    private final double sinPitch;
    private final double distance;
    private final double focal;
    private final double centreX;
    private final double centreY;
    private final double targetX;
    private final double targetY;
    private final double targetZ;

    private HoloCam(double x, double y, double width, double height, double yaw, double pitch, double distance,
            double targetX, double targetY, double targetZ, double fov) {
        if (!(width > 0.0) || !(height > 0.0)) {
            throw new IllegalArgumentException("a viewport needs a size, got " + width + " by " + height);
        }
        if (!(fov > 0.0) || !(fov < Math.PI)) {
            throw new IllegalArgumentException("a field of view lies between 0 and pi, got " + fov);
        }
        if (!(distance >= 0.0)) {
            throw new IllegalArgumentException("an orbit distance is not negative, got " + distance);
        }
        this.cosYaw = Math.cos(yaw);
        this.sinYaw = Math.sin(yaw);
        this.cosPitch = Math.cos(pitch);
        this.sinPitch = Math.sin(pitch);
        this.distance = distance;
        this.focal = height * 0.5 / Math.tan(fov / 2.0);
        this.centreX = x + width / 2.0;
        this.centreY = y + height / 2.0;
        this.targetX = targetX;
        this.targetY = targetY;
        this.targetZ = targetZ;
    }

    /**
     * A camera orbiting a point.
     *
     * @param x the viewport's left, GUI pixels
     * @param y the viewport's top
     * @param width the viewport's width
     * @param height the viewport's height
     * @param yaw the orbit's turn about the vertical, radians; at 0 the camera looks along {@code +Z}
     * @param pitch how far above the target's level the camera sits, radians
     * @param distance how far from the target it sits, scene units
     * @param targetX what it looks at
     * @param targetY what it looks at
     * @param targetZ what it looks at
     * @param fov the vertical field of view, radians
     * @return the camera
     */
    public static HoloCam orbit(double x, double y, double width, double height, double yaw, double pitch,
            double distance, double targetX, double targetY, double targetZ, double fov) {
        return new HoloCam(x, y, width, height, yaw, pitch, distance, targetX, targetY, targetZ, fov);
    }

    /**
     * An eye looking out.
     *
     * @param x the viewport's left, GUI pixels
     * @param y the viewport's top
     * @param width the viewport's width
     * @param height the viewport's height
     * @param eyeX where the eye is
     * @param eyeY where the eye is
     * @param eyeZ where the eye is
     * @param yaw the look's turn from {@code +Z} toward {@code +X}, radians
     * @param pitch the look's climb, radians
     * @param fov the vertical field of view, radians
     * @return the camera
     */
    public static HoloCam eye(double x, double y, double width, double height, double eyeX, double eyeY,
            double eyeZ, double yaw, double pitch, double fov) {
        return new HoloCam(x, y, width, height, -yaw, -pitch, 0.0, eyeX, eyeY, eyeZ, fov);
    }

    /**
     * A point in the camera's own frame.
     *
     * @param px the point
     * @param py the point
     * @param pz the point
     * @param out receives {@code {left, up, depth}}; depth is positive in front of the camera
     */
    public void toCamera(double px, double py, double pz, double[] out) {
        double x = px - targetX;
        double y = py - targetY;
        double z = pz - targetZ;
        double x1 = x * cosYaw + z * sinYaw;
        double z1 = -x * sinYaw + z * cosYaw;
        out[0] = x1;
        out[1] = y * cosPitch + z1 * sinPitch;
        out[2] = -y * sinPitch + z1 * cosPitch + distance;
    }

    /**
     * Projects a point onto the viewport.
     *
     * @param px the point
     * @param py the point
     * @param pz the point
     * @param out receives {@code {x, y, depth, pixels per scene unit at that depth}}
     * @return false when the point is at or behind the camera, and {@code out} is then not meaningful
     */
    public boolean project(double px, double py, double pz, double[] out) {
        double x = px - targetX;
        double y = py - targetY;
        double z = pz - targetZ;
        double x1 = x * cosYaw + z * sinYaw;
        double z1 = -x * sinYaw + z * cosYaw;
        double depth = -y * sinPitch + z1 * cosPitch + distance;
        if (depth < Math.max(1.0e-3, distance * 0.03)) {
            return false;
        }
        double scale = focal / depth;
        out[0] = centreX - x1 * scale;
        out[1] = centreY - (y * cosPitch + z1 * sinPitch) * scale;
        out[2] = depth;
        out[3] = scale;
        return true;
    }

    /** @return where the camera is */
    public double eyeX() {
        return targetX + distance * cosPitch * sinYaw;
    }

    /** @return where the camera is */
    public double eyeY() {
        return targetY + distance * sinPitch;
    }

    /** @return where the camera is */
    public double eyeZ() {
        return targetZ - distance * cosPitch * cosYaw;
    }

    /** @return pixels per radian at the viewport's centre: the focal length */
    public double focal() {
        return focal;
    }

    /**
     * Turns one angle toward another the short way round.
     *
     * @param from the angle held, radians
     * @param to the angle wanted
     * @param share how much of the way to go, 0 to 1
     * @return the angle moved to
     */
    public static double turnToward(double from, double to, double share) {
        double tau = 2.0 * Math.PI;
        double delta = ((to - from + Math.PI) % tau + tau) % tau - Math.PI;
        return from + delta * share;
    }
}
