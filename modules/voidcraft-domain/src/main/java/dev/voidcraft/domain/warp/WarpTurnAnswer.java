package dev.voidcraft.domain.warp;

import dev.voidcraft.model.space.Rotation;

/**
 * Whether a hull answers the field that is turning her (ADR-0171 Amendment 7). One that a clamp or a scenario holds
 * still never does, and must not be kept from going for it: she is given up on once she has neither turned nor been on
 * her lane for {@link #SILENT_TICKS}. It is timed from her own movement and not from the swing, because a lane that
 * keeps moving (an orbiting body's) begins a new swing every second.
 */
public final class WarpTurnAnswer {

    /** How long a hull may lie off her lane without turning before she is taken not to answer, ticks. */
    public static final int SILENT_TICKS = 100;
    /** How far she must turn for it to be an answer, degrees. */
    private static final double ANSWER_DEGREES = 1.0;

    private Rotation from;
    private long at;

    /**
     * @param yaw her heading as the swing begins, degrees
     * @param tick now
     */
    public WarpTurnAnswer(double yaw, long tick) {
        this(Rotation.ofAxisAngle(0, 1, 0, -Math.toRadians(yaw)), tick);
    }

    public WarpTurnAnswer(Rotation attitude, long tick) {
        this.from = attitude;
        this.at = tick;
    }

    public boolean silent(Rotation attitude, boolean linedUp, long tick) {
        // A roll can level the deck without shifting the bow. Opposite quaternion signs
        // describe the same attitude and must never restart the clock on a clamped hull.
        double dot = from.x() * attitude.x() + from.y() * attitude.y()
                + from.z() * attitude.z() + from.w() * attitude.w();
        double threshold = Math.cos(0.5 * Math.toRadians(ANSWER_DEGREES));
        if (linedUp || Math.abs(dot) <= threshold + 2 * Math.ulp(threshold)) {
            from = attitude;
            at = tick;
        }
        return tick - at > SILENT_TICKS;
    }

    /**
     * One tick of her.
     *
     * @param now her heading, degrees
     * @param linedUp whether she is on her lane and still
     * @param tick this tick
     * @return whether she has not answered for too long
     */
    public boolean silent(double now, boolean linedUp, long tick) {
        return silent(Rotation.ofAxisAngle(0, 1, 0, -Math.toRadians(now)), linedUp, tick);
    }
}
