package dev.voidcraft.domain.warp;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.WarpHeading;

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

    private double yaw;
    private long at;

    /**
     * @param yaw her heading as the swing begins, degrees
     * @param tick now
     */
    public WarpTurnAnswer(double yaw, long tick) {
        this.yaw = yaw;
        this.at = tick;
    }

    public WarpTurnAnswer(Rotation attitude, long tick) {
        this(WarpHeading.yawDegrees(attitude), tick);
    }

    public boolean silent(Rotation attitude, boolean linedUp, long tick) {
        return silent(WarpHeading.yawDegrees(attitude), linedUp, tick);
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
        if (linedUp || Math.abs(WarpHeading.turnDegrees(yaw, now)) >= ANSWER_DEGREES) {
            yaw = now;
            at = tick;
        }
        return tick - at > SILENT_TICKS;
    }
}
