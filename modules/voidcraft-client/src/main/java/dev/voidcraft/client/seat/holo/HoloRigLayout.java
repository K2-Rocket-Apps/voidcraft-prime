package dev.voidcraft.client.seat.holo;

import java.util.Objects;

/**
 * Where each of a rig's projections stands in the seat's own space (ADR-0126 D2).
 *
 * <p><b>Seat-local space.</b> Metres from the middle of the chair's floor cell: {@code +x} to the seated pilot's
 * right, {@code +y} up, {@code +z} the way the chair faces. Nothing here knows a ship, a world or a camera;
 * {@link SeatFrame} is the one named conversion from here to the ship's own block space.
 *
 * <p>Every sheet is a patch of a cylinder whose axis runs vertically through the seated eye, so every point of it
 * is the same distance from the eye and none of it is seen edge on. {@link #point} gives a point of one at sheet
 * coordinates {@code (u, v)}: {@code u} from its left edge (0) to its right (1), {@code v} from its top (0) to its
 * bottom (1), as its texture is painted.
 */
public final class HoloRigLayout {

    /**
     * The seated eye above the chair's floor, metres: where a rider's eye is held by the seat entity (its riding
     * offset, a player's riding offset and standing eye height).
     */
    public static final double EYE_HEIGHT = 1.29;

    /** The head-look clamp the seat applies, either side of straight ahead, degrees. */
    public static final double YAW_CLAMP_DEGREES = 115.0;

    /** How far the head may look down, degrees. */
    public static final double PITCH_DOWN_DEGREES = 60.0;

    /** How far the head may look up, degrees. */
    public static final double PITCH_UP_DEGREES = 70.0;

    private HoloRigLayout() {
    }

    /**
     * A point of a sheet, in seat-local metres.
     *
     * @param panel the sheet
     * @param u from its left edge (0) to its right (1)
     * @param v from its top (0) to its bottom (1)
     * @param out receives x, y, z
     */
    public static void point(RigPanel panel, double u, double v, double[] out) {
        Objects.requireNonNull(panel, "panel");
        double distance = panel.distanceMetres();
        double azimuth = Math.toRadians(panel.yawDegrees()) + (u - 0.5) * panel.widthMetres() / distance;
        double elevation = Math.toRadians(panel.pitchDegrees());
        double sinA = Math.sin(azimuth);
        double cosA = Math.cos(azimuth);
        double sinE = Math.sin(elevation);
        double cosE = Math.cos(elevation);
        double up = (0.5 - v) * panel.heightMetres();
        // The sheet's middle row at this azimuth, then up its own vertical, which leans back with its pitch so the
        // sheet faces the eye.
        out[0] = distance * sinA * cosE - up * sinA * sinE;
        out[1] = EYE_HEIGHT + distance * sinE + up * cosE;
        out[2] = distance * cosA * cosE - up * cosA * sinE;
    }

    /**
     * The middle of a projection, in seat-local metres: a sheet's centre, or the globe's.
     *
     * @param panel the projection
     * @return x, y, z
     */
    public static double[] centre(RigPanel panel) {
        double[] out = new double[3];
        point(panel, 0.5, 0.5, out);
        return out;
    }

    /**
     * Half a projection's angular width as seen from the eye, degrees.
     *
     * @param panel the projection
     * @return the half-width
     */
    public static double halfWidthDegrees(RigPanel panel) {
        if (!panel.sheet()) {
            return Math.toDegrees(Math.asin(Math.min(1.0, panel.widthMetres() / 2.0 / panel.distanceMetres())));
        }
        return Math.toDegrees(panel.widthMetres() / 2.0 / panel.distanceMetres());
    }

    /**
     * Half a projection's angular height as seen from the eye, degrees.
     *
     * @param panel the projection
     * @return the half-height
     */
    public static double halfHeightDegrees(RigPanel panel) {
        if (!panel.sheet()) {
            return halfWidthDegrees(panel);
        }
        return Math.toDegrees(Math.atan(panel.heightMetres() / 2.0 / panel.distanceMetres()));
    }
}
