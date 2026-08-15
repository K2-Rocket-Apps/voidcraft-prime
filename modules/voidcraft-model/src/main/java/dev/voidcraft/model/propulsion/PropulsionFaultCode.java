package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Recoverable propulsion-system failures. A code no operation can return is a placeholder, so
 * the set is pinned by a test.
 */
public enum PropulsionFaultCode {

    /**
     * The ship has no propulsion state: never active this process, or already retired.
     *
     * <p>Produced by request, solve, and inspection lookups.
     */
    SHIP_UNKNOWN(FaultClass.DEGRADED),

    /**
     * The handle names an incarnation other than the live one.
     *
     * <p>Produced by request and solve after reload, split, or any epoch bump.
     */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /**
     * The tick's physics view has no kinematics for this ship, so mass, centre of mass, and
     * inertia are unknown and no demand can be sized.
     *
     * <p>Produced by solve, including the one-tick window before a ship's first published frame.
     */
    PHYSICS_VIEW_UNAVAILABLE(FaultClass.TRANSIENT),

    /**
     * The command named a client origin. Clients submit Helm intent through Issue #13's session
     * surface; they never choose actuator force.
     *
     * <p>Produced by {@code PropulsionCommands} for every request.
     */
    UNAUTHORIZED_ORIGIN(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    PropulsionFaultCode(FaultClass faultClass) {
        this.faultClass = faultClass;
    }

    /**
     * How this fault must be handled.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return faultClass;
    }
}
