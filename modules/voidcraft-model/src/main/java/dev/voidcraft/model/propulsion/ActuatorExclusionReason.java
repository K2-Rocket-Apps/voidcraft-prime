package dev.voidcraft.model.propulsion;

/**
 * Why an actuator was removed from the feasible set before the solver ran.
 *
 * <p>Every exclusion is traceable: the issue forbids hiding missing authority behind a generic
 * handling debuff, and the way that rule stays honest is that each actuator the solver did not see
 * names the check that removed it. The reasons are ordered by the reduction order documented on
 * {@link ActuatorFeasibility#reduce} — the first check that fails is the reason reported, so a
 * destroyed, depowered thruster reports {@link #DESTROYED} rather than an arbitrary one of the two.
 * Each constant is reachable and pinned by a test; a reason no reduction can produce would be a
 * placeholder wearing an enum's clothes.
 */
public enum ActuatorExclusionReason {

    /** Terminal physical destruction: {@code ComponentOperatingState.DESTROYED}. */
    DESTROYED,

    /** Offline for a non-terminal reason the component system recorded: {@code INOPERATIVE}. */
    INOPERATIVE,

    /** Deliberately taken offline: {@link ActuatorControlState#DISABLED}. */
    DISABLED,

    /** Thermal lockout: {@link ActuatorControlState#HEAT_LOCKED}. */
    HEAT_LOCKED,

    /** No power available at all; a partially powered actuator is scaled, not excluded. */
    POWER_STARVED,

    /** The demand lies outside the actuator's {@link AlignmentConstraint} admission cone. */
    ALIGNMENT_EXCLUDED,

    /**
     * A lift engine that would push the hull down, in a dimension with gravity: gravity already does
     * that, and the hull flies as she did before she carried one. It is held for weightless flight
     * ({@code FlightEnvironment.SPACE}), where nothing else stops a climb. Not a fault: nothing is
     * missing, and no console counts it as lost authority. Applied after the reduction above, by the
     * propulsion system, which knows where the hull is.
     */
    GRAVITY_HELD
}
