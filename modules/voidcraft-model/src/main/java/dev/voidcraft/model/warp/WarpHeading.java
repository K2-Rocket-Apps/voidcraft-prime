package dev.voidcraft.model.warp;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;

/**
 * Which way a warping ship points. A ship goes to warp bow first, down her lane (the bridge demo Movie's normal warp:
 * the bubble forms round her, she stretches along her bow and flashes away ahead of it), so before her spin-up she is
 * turned to face it. Seen live (2026-12-27): she arrived facing the lane she came down, and the trip home runs the
 * other way, so she left stern first while every effect ran down the lane; the outside view showed her "going
 * backwards".
 *
 * <p>Angles are Minecraft's yaw: 0 faces south (+z, the way every blueprint's bow is built), 90 faces west (-x).
 */
public final class WarpHeading {

    /** How far off her lane she may point and still go without being turned first, degrees. */
    public static final double ALIGN_TOLERANCE_DEGREES = 2.0;

    private WarpHeading() {
    }

    /**
     * @param dx the lane's direction, x (need not be unit length)
     * @param dz the lane's direction, z
     * @return the level rotation that points her bow (model +z) down the lane
     * @throws IllegalArgumentException when the direction has no level length
     */
    public static Rotation alongLane(double dx, double dz) {
        if (!(Math.hypot(dx, dz) > 1e-9)) {
            throw new IllegalArgumentException("a lane needs a level direction, got (" + dx + ", " + dz + ")");
        }
        return Rotation.ofAxisAngle(0, 1, 0, Math.atan2(dx, dz));
    }

    /**
     * @param rotation her rotation
     * @return the yaw of her bow, degrees in (-180, 180]
     */
    public static double yawDegrees(Rotation rotation) {
        WorldVector bow = rotation.rotate(new ModelVector(0, 0, 1));
        return wrap(Math.toDegrees(Math.atan2(-bow.x(), bow.z())));
    }

    /**
     * @param fromYaw where she pointed, degrees
     * @param toYaw where she points now, degrees
     * @return the shortest turn from one to the other, degrees in (-180, 180]
     */
    public static double turnDegrees(double fromYaw, double toYaw) {
        return wrap(toYaw - fromYaw);
    }

    /** How far the deck lies from upright, in degrees. */
    public static double tiltDegrees(Rotation rotation) {
        double up = rotation.rotate(new ModelVector(0, 1, 0)).y();
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, up))));
    }

    /**
     * @param rotation her rotation
     * @param dx the lane's direction, x
     * @param dz the lane's direction, z
     * @return whether she points further off her lane than {@link #ALIGN_TOLERANCE_DEGREES}
     */
    public static boolean needsAlign(Rotation rotation, double dx, double dz) {
        return tiltDegrees(rotation) > ALIGN_TOLERANCE_DEGREES
                || Math.abs(turnDegrees(yawDegrees(rotation), yawDegrees(alongLane(dx, dz)))) > ALIGN_TOLERANCE_DEGREES;
    }

    /** An angle wrapped into (-180, 180]. */
    static double wrap(double degrees) {
        double d = degrees % 360.0;
        if (d <= -180.0) {
            d += 360.0;
        } else if (d > 180.0) {
            d -= 360.0;
        }
        return d;
    }
}
