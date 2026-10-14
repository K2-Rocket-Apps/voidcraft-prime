package dev.voidcraft.client.seat;

/**
 * Turns a seated pilot's held keys and virtual stick into the six axis bytes the seat channel carries
 * (ADR-0126 D4), in ship-local axes (ADR-0062: +X port, +Y up, +Z forward), with the Helm console's rotation signs
 * ({@code HelmManeuvers}): positive yaw swings the bow to port, the bow rising is a negative pitch, and the port side
 * dropping is a negative roll.
 */
public final class StickComposer {

    /** Full deflection on the wire. */
    public static final int FULL = 127;

    private StickComposer() {
    }

    /**
     * The held keys of one tick.
     *
     * @param forward the forward key
     * @param back the back key
     * @param left the strafe-left key (port)
     * @param right the strafe-right key (starboard)
     * @param up the up key
     * @param down the down key
     * @param pitchUp the pitch-up key
     * @param pitchDown the pitch-down key
     * @param yawLeft the yaw-left key (to port)
     * @param yawRight the yaw-right key (to starboard)
     * @param rollLeft the roll-left key
     * @param rollRight the roll-right key
     */
    public record Keys(boolean forward, boolean back, boolean left, boolean right, boolean up, boolean down,
            boolean pitchUp, boolean pitchDown, boolean yawLeft, boolean yawRight, boolean rollLeft,
            boolean rollRight) {

        /** Nothing held. */
        public static final Keys NONE =
                new Keys(false, false, false, false, false, false, false, false, false, false, false, false);
    }

    /**
     * @param keys what is held
     * @param stick the virtual stick, or null when mouse flight is off
     * @return translate x, y, z, then pitch, yaw, roll, each in [-127, 127]
     */
    public static int[] compose(Keys keys, VirtualStick stick) {
        double pitch = axis(keys.pitchUp(), keys.pitchDown());
        double yaw = axis(keys.yawLeft(), keys.yawRight());
        if (stick != null) {
            pitch = clamp(pitch + stick.pitchDeflection());
            yaw = clamp(yaw + stick.yawDeflection());
        }
        return new int[] {
            bytes(axis(keys.left(), keys.right())),
            bytes(axis(keys.up(), keys.down())),
            bytes(axis(keys.forward(), keys.back())),
            // Pitching the bow up is a negative turn about +X (port), as the Helm console's PITCH_UP is: the solo
            // shuttle smoke found the seat's Up arrow pitching her bow down when this was sent unnegated.
            bytes(-pitch),
            bytes(yaw),
            // A roll to the left lowers the port wing: about +Z, that is a negative roll in a right-handed frame.
            bytes(-axis(keys.rollLeft(), keys.rollRight())),
        };
    }

    private static double axis(boolean positive, boolean negative) {
        return (positive ? 1.0 : 0.0) - (negative ? 1.0 : 0.0);
    }

    private static double clamp(double value) {
        return Math.max(-1.0, Math.min(1.0, value));
    }

    private static int bytes(double deflection) {
        return (int) Math.round(clamp(deflection) * FULL);
    }
}
