package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.model.space.ModelVector;

/**
 * The camera the Tactical holo console's 3D scenes are projected with (ADR-0135 Amendment 3): an orbit about a
 * point, or an eye looking out, onto a rectangle of GUI pixels.
 *
 * <p>The scene's axes are the world's and the ship's: {@code +Y} up, and looking along {@code +Z} puts {@code +X} on
 * the left, as in the game (facing south, east is to the left). Nothing here names a Minecraft type, so the projection
 * every page shares is tested without a client.
 */
public final class HoloCam {

    private final ModelVector left;
    private final ModelVector up;
    private final ModelVector forward;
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
        double cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
        left = new ModelVector(cy, 0, sy);
        up = new ModelVector(-sy * sp, cp, cy * sp);
        forward = new ModelVector(-sy * cp, -sp, cy * cp);
        this.distance = distance;
        this.focal = height * 0.5 / Math.tan(fov / 2.0);
        this.centreX = x + width / 2.0;
        this.centreY = y + height / 2.0;
        this.targetX = targetX;
        this.targetY = targetY;
        this.targetZ = targetZ;
    }

    /** Express the same eye and view axes in a hull rolled and pitched about its centre. */
    public HoloCam inHull(double pitch, double roll) {
        return pitch == 0 && roll == 0 ? this : new HoloCam(this, pitch, roll);
    }

    private HoloCam(HoloCam desk, double pitch, double roll) {
        double cp = Math.cos(pitch), sp = Math.sin(pitch), cr = Math.cos(roll), sr = Math.sin(roll);
        left = local(desk.left, cp, sp, cr, sr);
        up = local(desk.up, cp, sp, cr, sr);
        forward = local(desk.forward, cp, sp, cr, sr);
        double vertical = desk.targetY * cp - desk.targetZ * sp;
        targetX = desk.targetX * cr + vertical * sr;
        targetY = vertical * cr - desk.targetX * sr;
        targetZ = desk.targetY * sp + desk.targetZ * cp;
        distance = desk.distance;
        focal = desk.focal;
        centreX = desk.centreX;
        centreY = desk.centreY;
    }

    private static ModelVector local(ModelVector v, double cp, double sp, double cr, double sr) {
        double vertical = v.y() * cp - v.z() * sp;
        return new ModelVector(v.x() * cr + vertical * sr, vertical * cr - v.x() * sr, v.y() * sp + v.z() * cp);
    }

    /** @return the unit vector toward the left edge of the image */
    public ModelVector left() {
        return left;
    }

    /** @return the unit vector toward the top edge of the image */
    public ModelVector up() {
        return up;
    }

    /** @return the unit vector from the eye through the centre of the image */
    public ModelVector forward() {
        return forward;
    }

    private static double dot(ModelVector axis, double x, double y, double z) {
        return x * axis.x() + y * axis.y() + z * axis.z();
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
        out[0] = dot(left, x, y, z);
        out[1] = dot(up, x, y, z);
        out[2] = dot(forward, x, y, z) + distance;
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
        double depth = dot(forward, x, y, z) + distance;
        if (depth < Math.max(1.0e-3, distance * 0.03)) {
            return false;
        }
        double scale = focal / depth;
        out[0] = centreX - dot(left, x, y, z) * scale;
        out[1] = centreY - dot(up, x, y, z) * scale;
        out[2] = depth;
        out[3] = scale;
        return true;
    }

    /** @return where the camera is */
    public double eyeX() {
        return targetX - distance * forward.x();
    }

    /** @return where the camera is */
    public double eyeY() {
        return targetY - distance * forward.y();
    }

    /** @return where the camera is */
    public double eyeZ() {
        return targetZ - distance * forward.z();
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
