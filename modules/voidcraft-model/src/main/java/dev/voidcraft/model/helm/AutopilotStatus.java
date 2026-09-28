package dev.voidcraft.model.helm;

/**
 * How an engaged autopilot is getting on, as the Helm console and {@code inspect flight} name it.
 */
public enum AutopilotStatus {

    /** Not engaged. */
    OFF,

    /** Holding position: {@link AutopilotMode#HOLD}. */
    HOLDING,

    /** Flying toward its destination and not yet there. */
    EN_ROUTE,

    /** Within the arrival tolerance of a waypoint or standoff point and nearly stopped. */
    ARRIVED,

    /** {@link AutopilotMode#FOLLOW} at its standoff point, matching the target's velocity. */
    TRACKING,

    /**
     * The target the mode flies relative to is no longer one the seat that engaged it can
     * navigate by — decayed, lost, or never classified — so she holds where she was when it went.
     */
    TARGET_LOST,

    /** The throttle is at zero: the stick the autopilot moves asks for nothing. */
    NO_THRUST
}
