package dev.voidcraft.model.physics;

/**
 * How far a ship turned between two of her rotations, and whether that was a teleport. One rule for the server's
 * dragger ({@code VsEntityDragging}) and the client's ({@code VsClientDragGuard},
 * {@code ShipTeleportInterpolationMixin}), so neither drags, nor eases, a ship the other has taken as teleported.
 */
public final class TeleportTurn {

    /**
     * The turn, in degrees, beyond which a ship is taken to have been turned by a teleport rather than flown round in
     * one tick. The hardest any ship turns is the Halcyon's 90 degrees a second, 4.5 a tick, and a client five ticks
     * behind sees 22.5 at once; a warp's ENGAGE turn swings her in place by up to 180 (the Cosco hang, 2026-12-29:
     * 88 degrees, her position unchanged, so nothing counted it a teleport).
     */
    public static final double DEGREES = 30;

    private TeleportTurn() {
    }

    /**
     * The angle of the turn from one unit quaternion to another, the short way round, whatever the sign of either.
     *
     * @return degrees, 0 to 180
     */
    public static double degrees(double ax, double ay, double az, double aw, double bx, double by, double bz,
            double bw) {
        double dot = Math.abs(ax * bx + ay * by + az * bz + aw * bw);
        return Math.toDegrees(2 * Math.acos(Math.min(1, dot)));
    }

    /** @return whether a turn of that size is a teleport */
    public static boolean teleported(double degrees) {
        return degrees > DEGREES;
    }
}
