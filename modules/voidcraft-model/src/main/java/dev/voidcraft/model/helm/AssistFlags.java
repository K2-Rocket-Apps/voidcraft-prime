package dev.voidcraft.model.helm;

/**
 * Which flight assists are armed for one Helm intent.
 *
 * <p>Assists never apply force of their own. They contribute an extra
 * {@link dev.voidcraft.model.propulsion.AccelerationRequest} that the same Issue #12 allocator
 * meets or saturates. A flag with no target (heading hold without a heading, velocity match
 * without a velocity) is a no-op, not a hidden zero-rate demand.
 *
 * @param damping oppose current linear and angular velocity
 * @param headingHold drive the bow toward a world heading
 * @param velocityMatch drive world linear velocity toward a target
 * @param hover carry the hull's weight: ask the actuators that can push against gravity for one
 *     gravity's worth of support on top of the stick, so a ship that has lifted off holds its
 *     altitude when the stick is centred instead of falling out of the sky. Support is not a
 *     maneuver: it never admits a main engine's alignment cone (see
 *     {@link dev.voidcraft.model.propulsion.AccelerationRequest#supportMetresPerSecondSquared})
 * @param angularDamping independently oppose angular velocity without hover levelling
 * @param linearDamping independently oppose linear velocity
 * @param weightSupport carry weight without hover's attitude or climb servo
 */
public record AssistFlags(boolean damping, boolean headingHold, boolean velocityMatch, boolean hover,
        boolean angularDamping, boolean linearDamping, boolean weightSupport) {

    /** No assists armed. */
    public static final AssistFlags NONE = new AssistFlags(false, false, false, false);

    /** Damping only: the safe default after an emergency stop clears stick. */
    public static final AssistFlags DAMPING = new AssistFlags(true, false, false, false);

    /** Weight support only: what every Helm console maneuver arms. */
    public static final AssistFlags HOVER = new AssistFlags(false, false, false, true);

    /** Damping and weight support: an emergency stop, or a helm nobody is flying, in the air. */
    public static final AssistFlags HOLD = new AssistFlags(true, false, false, true);

    /** Fighter control loss: damp both velocities and carry weight without levelling attitude. */
    public static final AssistFlags FIGHTER_HOLD = new AssistFlags(false, false, false, false, true, true, true);

    /**
     * The original flags retain their full damping and hover semantics.
     *
     * @param damping oppose current linear and angular velocity
     * @param headingHold drive the bow toward a world heading
     * @param velocityMatch drive world linear velocity toward a target
     * @param hover carry weight with legacy attitude and climb servos
     */
    public AssistFlags(boolean damping, boolean headingHold, boolean velocityMatch, boolean hover) {
        this(damping, headingHold, velocityMatch, hover, false, false, false);
    }

    /**
     * The three original assists, without weight support.
     *
     * @param damping oppose current linear and angular velocity
     * @param headingHold drive the bow toward a world heading
     * @param velocityMatch drive world linear velocity toward a target
     */
    public AssistFlags(boolean damping, boolean headingHold, boolean velocityMatch) {
        this(damping, headingHold, velocityMatch, false);
    }

    /**
     * Whether any assist is armed.
     *
     * @return true when at least one flag is set
     */
    public boolean any() {
        return damping || headingHold || velocityMatch || hover || angularDamping || linearDamping || weightSupport;
    }
}
