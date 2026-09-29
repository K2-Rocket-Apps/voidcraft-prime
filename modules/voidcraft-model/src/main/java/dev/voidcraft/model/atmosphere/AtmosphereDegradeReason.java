package dev.voidcraft.model.atmosphere;

/**
 * Why an atmosphere solve refused to move gas this tick.
 *
 * <p>ADR-0032 D6 requires the pressure step to degrade rather than flow gas across a topology known
 * to be behind, and ADR-0034 D4 repeats it: every one of these is a state in which the compartments
 * and connections the solver would read are not a description of the ship. Naming the reason is
 * what lets a bridge readout say it is stale instead of showing a confidently wrong number.
 */
public enum AtmosphereDegradeReason {

    /** The solve ran. */
    NONE,

    /** The ship has no published compartment topology at all. */
    NO_TOPOLOGY,

    /** The live grid is ahead of the published view; membership and volumes are not current. */
    TOPOLOGY_DIRTY,

    /** Split/merge ownership is unassigned, so compartments may not belong to this ship. */
    OWNERSHIP_INVALID,

    /** The ship is not admitted, or the caller's incarnation has been superseded. */
    SHIP_NOT_LIVE,
    /**
     * The ship is still being built into the world, so her rooms have not all been enclosed yet: she
     * is given her air, all of it at once, when she has arrived (Issue #279).
     */
    ARRIVING
}
