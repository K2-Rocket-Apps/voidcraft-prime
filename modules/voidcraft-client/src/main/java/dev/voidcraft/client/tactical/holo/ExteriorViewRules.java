package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Objects;
import java.util.Optional;

/**
 * The rules the holo console's exterior view obeys (ADR-0135 Amendment 3, B6), apart from Minecraft so they are
 * tested: which of the ship's cameras may be looked through, how far a hull camera turns, and where a point falls in
 * a camera's picture.
 */
public final class ExteriorViewRules {

    private ExteriorViewRules() {
    }

    /**
     * Whether a camera may be looked through, by the main viewer's own rule (ADR-0078): the chase view while one
     * camera works, a sector while its camera is live or degraded, nothing while the viewer's words have not arrived
     * or the client cannot take a picture at all.
     *
     * @param status the ship's viewer, as the console's status words carry it
     * @param supported whether this client can render a camera's picture
     * @param sector the sector, or null for the chase view
     * @return whether it may be looked through
     */
    public static boolean allowed(Optional<ViewerStatus> status, boolean supported, ViewerSector sector) {
        Objects.requireNonNull(status, "status");
        if (status.isEmpty() || !supported) {
            return false;
        }
        return works(sector == null ? status.get().chase() : status.get().state(sector));
    }

    private static boolean works(ViewerSectorState state) {
        return state == ViewerSectorState.LIVE || state == ViewerSectorState.DEGRADED;
    }

    /**
     * A hull camera's turn held within its gimbal: scaled back along the same direction, so it never turns further
     * off its axis than {@code limit} degrees however it was asked.
     *
     * @return {@code {yaw, pitch}}, degrees
     */
    public static double[] clampGimbal(double yaw, double pitch, double limit) {
        double off = Math.hypot(yaw, pitch);
        if (off <= limit || off == 0.0) {
            return new double[] {yaw, pitch};
        }
        return new double[] {yaw * limit / off, pitch * limit / off};
    }

    /**
     * The turn that points a camera at a point, in its own frame, within its gimbal: a positive yaw turns right and a
     * positive pitch looks down, as {@code SeatExteriorCamera.look} turns it.
     *
     * @param forward the camera's straight-ahead axis, a unit vector
     * @param up its up, a unit vector at right angles to it
     * @param eye where it stands
     * @param target the point
     * @param limit the gimbal's reach, degrees
     * @return {@code {yaw, pitch}}, degrees
     */
    public static double[] aim(double[] forward, double[] up, double[] eye, double[] target, double limit) {
        double tx = target[0] - eye[0];
        double ty = target[1] - eye[1];
        double tz = target[2] - eye[2];
        // left = up x forward
        double lx = up[1] * forward[2] - up[2] * forward[1];
        double ly = up[2] * forward[0] - up[0] * forward[2];
        double lz = up[0] * forward[1] - up[1] * forward[0];
        double ahead = tx * forward[0] + ty * forward[1] + tz * forward[2];
        double right = -(tx * lx + ty * ly + tz * lz);
        double above = tx * up[0] + ty * up[1] + tz * up[2];
        double yaw = Math.toDegrees(Math.atan2(right, ahead));
        double pitch = -Math.toDegrees(Math.atan2(above, Math.hypot(right, ahead)));
        return clampGimbal(yaw, pitch, limit);
    }

    /**
     * Where a world point falls in a view's picture.
     *
     * @param out the point in the view's pixels, {@code x, y}, down from the top
     * @return whether it is in front of the camera
     */
    public static boolean project(ViewPose view, double x, double y, double z, double[] out) {
        double dx = x - view.eyeX();
        double dy = y - view.eyeY();
        double dz = z - view.eyeZ();
        double ahead = dx * view.forwardX() + dy * view.forwardY() + dz * view.forwardZ();
        if (ahead <= 0.05) {
            return false;
        }
        double focal = view.focalPixels();
        out[0] = view.width() / 2.0 + (dx * view.rightX() + dy * view.rightY() + dz * view.rightZ()) / ahead * focal;
        out[1] = view.height() / 2.0 - (dx * view.upX() + dy * view.upY() + dz * view.upZ()) / ahead * focal;
        return true;
    }
}
