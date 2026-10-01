package dev.voidcraft.model.helm;

/**
 * What the Helm's autopilot has been told to fly (Issue #283, ADR-0077).
 *
 * <p>Every mode flies the same {@link HelmIntent} a pilot's keys make, through the same
 * {@link FlightController} and the same allocator: the autopilot is a pilot that moves the stick,
 * not a second way to move a ship.
 */
public enum AutopilotMode {

    /** Nothing: the stick is the pilot's. */
    OFF,

    /** Keep station where she was when the mode engaged. */
    HOLD,

    /** Fly to a world waypoint and stop there. */
    GOTO,

    /** Close on the Helm's target to a standoff distance and stop there. */
    APPROACH,

    /** Keep station at a standoff distance from the Helm's target as it moves. */
    FOLLOW,

    /**
     * Keep going: ahead along the heading she had when the mode engaged, level at the height she had,
     * at the throttle's share of cruising speed, until told otherwise (ADR-0091). Appended, so every
     * earlier mode keeps its ordinal on the console's wire.
     */
    CRUISE,

    /**
     * Circle the Helm's target at a standoff distance, fast, holding it at a bearing off her bow as she goes
     * round, so every weapon that bears keeps bearing while she is a moving target herself (ADR-0093). How
     * fast is the throttle's share of what her thrust can hold on that circle. Appended.
     */
    ORBIT;

    /**
     * Whether this mode flies relative to a contact rather than a fixed point.
     *
     * @return true for {@link #APPROACH}, {@link #FOLLOW} and {@link #ORBIT}
     */
    public boolean needsTarget() {
        return this == APPROACH || this == FOLLOW || this == ORBIT;
    }
}
