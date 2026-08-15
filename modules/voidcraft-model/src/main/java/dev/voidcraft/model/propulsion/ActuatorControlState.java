package dev.voidcraft.model.propulsion;

/**
 * Whether an actuator may currently be commanded, separate from its physical integrity.
 *
 * <p>Health answers "is it broken?"; this answers "is it allowed to fire?". The two are separate
 * because they change for different reasons and are reduced in a documented order — see
 * {@link ActuatorFeasibility#reduce}. {@link #HEAT_LOCKED} exists now, with a reachable exclusion
 * and tests, so the heat system that later sets it (Issue #17's family) changes who writes the
 * value rather than the feasibility contract.
 */
public enum ActuatorControlState {

    /** May be commanded. */
    ENABLED,

    /** Deliberately taken offline by crew or automation. */
    DISABLED,

    /** Locked out by thermal protection until heat clears. */
    HEAT_LOCKED
}
