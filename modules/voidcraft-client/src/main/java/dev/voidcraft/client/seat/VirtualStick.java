package dev.voidcraft.client.seat;

/**
 * Mouse flight's virtual joystick (ADR-0125 D6): the mouse moves a stick that stays where it is put, as a hand on a
 * real stick would, rather than turning the camera.
 *
 * <p>Mouse movement arrives as the degrees the camera would have turned. The stick's offset is that movement summed
 * and held inside a circle {@link #RADIUS_DEGREES} across; its deflection on each axis is the offset over the radius,
 * with a small dead zone so a resting hand centres the ship. Nothing here touches a ship: the deflection becomes an
 * ordinary Helm intent the server decides.
 */
public final class VirtualStick {

    /** How far the mouse moves the stick to full deflection, in camera degrees. */
    public static final double RADIUS_DEGREES = 14.0;
    /** The fraction of the radius inside which the stick reads as centred. */
    public static final double DEAD_ZONE = 0.06;

    private double yaw;
    private double pitch;

    /**
     * Moves the stick by what the mouse would have turned the camera.
     *
     * @param yawDegrees the camera yaw the mouse asked for; positive turns the view right
     * @param pitchDegrees the camera pitch the mouse asked for; positive looks down
     */
    public void move(double yawDegrees, double pitchDegrees) {
        if (!Double.isFinite(yawDegrees) || !Double.isFinite(pitchDegrees)) {
            return;
        }
        yaw += yawDegrees;
        pitch += pitchDegrees;
        double length = Math.hypot(yaw, pitch);
        if (length > RADIUS_DEGREES) {
            yaw *= RADIUS_DEGREES / length;
            pitch *= RADIUS_DEGREES / length;
        }
    }

    /** Returns the stick to the centre. */
    public void centre() {
        yaw = 0.0;
        pitch = 0.0;
    }

    /**
     * @return the yaw deflection in [-1, 1], positive swinging the bow to port (left), so a mouse moved right turns
     *     the ship right (ADR-0062: positive yaw is to port)
     */
    public double yawDeflection() {
        return deflection(-yaw);
    }

    /** @return the pitch deflection in [-1, 1], positive pitching the bow up, so a mouse pushed forward raises it */
    public double pitchDeflection() {
        return deflection(-pitch);
    }

    /** @return the stick's offset as a fraction of full deflection, 0 to 1, for drawing its ring */
    public double magnitude() {
        return Math.min(1.0, Math.hypot(yaw, pitch) / RADIUS_DEGREES);
    }

    /** @return the offset in camera degrees, x then y, for drawing the stick's marker */
    public double[] offsetDegrees() {
        return new double[] {yaw, pitch};
    }

    private static double deflection(double degrees) {
        double fraction = degrees / RADIUS_DEGREES;
        double magnitude = Math.abs(fraction);
        if (magnitude <= DEAD_ZONE) {
            return 0.0;
        }
        double scaled = (Math.min(1.0, magnitude) - DEAD_ZONE) / (1.0 - DEAD_ZONE);
        return Math.copySign(scaled, fraction);
    }
}
