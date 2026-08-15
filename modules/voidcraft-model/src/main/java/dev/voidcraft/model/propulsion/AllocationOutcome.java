package dev.voidcraft.model.propulsion;

/**
 * How an allocation ended, for diagnostics and the causal journal.
 *
 * <p>Three named outcomes rather than a boolean, because the two ways of missing a demand need
 * different responses: a saturated ship needs less asked of it, an infeasible demand needs
 * different actuators. The residual wrench on {@link AllocationResult} is the quantitative
 * answer; this is the classification a bridge console or a journal entry can name.
 */
public enum AllocationOutcome {

    /** The scaled residual is inside tolerance: the ship can do what was asked. */
    ACHIEVED,

    /** At least one actuator is pinned at its limit and residual remains: out of authority. */
    SATURATED,

    /** Residual remains and nothing is pinned: no feasible actuator can serve that direction. */
    INFEASIBLE
}
