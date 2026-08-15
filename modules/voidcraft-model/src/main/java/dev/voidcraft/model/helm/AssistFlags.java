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
 */
public record AssistFlags(boolean damping, boolean headingHold, boolean velocityMatch) {

    /** No assists armed. */
    public static final AssistFlags NONE = new AssistFlags(false, false, false);

    /** Damping only: the safe default after an emergency stop clears stick. */
    public static final AssistFlags DAMPING = new AssistFlags(true, false, false);

    /**
     * Whether any assist is armed.
     *
     * @return true when at least one flag is set
     */
    public boolean any() {
        return damping || headingHold || velocityMatch;
    }
}
