package dev.voidcraft.model.helm;

/**
 * Actionable Helm session status replicated with control authority.
 *
 * <p>These are presentation labels derived from authoritative state, not a second simulation.
 * {@link #SATURATED} and {@link #INFEASIBLE} come from the allocator; {@link #POWER_STARVED}
 * is the same residual plus a named power exclusion; client correction must not hide them.
 */
public enum HelmStatus {

    /** No operator, no demand. */
    IDLE,

    /** A token is held and the last intent was admitted. */
    UNDER_CONTROL,

    /** Emergency stop is latched; stick is ignored. */
    EMERGENCY_STOP,

    /** The allocator met the demand. */
    ACHIEVED,

    /** At least one actuator is pinned and a residual remains. */
    SATURATED,

    /** A residual remains and no actuator is pinned: the layout cannot produce the ask. */
    INFEASIBLE,

    /** Feasible actuators were removed for power starvation. Distinct so the bridge can say why. */
    POWER_STARVED,

    /** The last solve could not run. */
    ALLOCATOR_FAILED,

    /** The holder disconnected or the token was revoked. */
    DISCONNECTED,

    /** The ship left {@code ACTIVE}. */
    UNLOADED
}
