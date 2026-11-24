package dev.voidcraft.model.drone;

/**
 * The server's drone state machine, spec section 5.2. Every transition is a server event; the client selects its
 * GeckoLib animation from the replicated state and progress.
 */
public enum DroneState {
    /** Clamped in its bay with a full battery, ready. */
    DOCKED_IDLE(true, false),
    /** Clamped in its bay, charging from ship power. */
    DOCKED_CHARGING(true, false),
    /** Clamped in a powered bay being repaired (materials, power and time). */
    SERVICING(true, false),
    /** Clamped, systems coming up for a launch. */
    POWERING_UP(true, false),
    /** Arms unfold, thrusters deploy, clamps release while the bay cycles its door. */
    PREFLIGHT(true, false),
    /** Flying a planned path to its work. */
    TRANSIT(false, true),
    /** On station, scanning the damage before work. */
    SCANNING(false, true),
    /** Holding a {@code RepairSystem} action. */
    REPAIRING(false, true),
    /** Tools stowing after an action. */
    RETRACT_TOOLS(false, true),
    /** Hovering on station between orders, or paused. */
    HOLDING(false, true),
    /** Flying home because its hold is empty. */
    RESUPPLY_RETURN(false, true),
    /** Flying home on a recall order, the Fleet Battle lock, or a low battery. */
    EMERGENCY_RECALL(false, true),
    /** Flying home. */
    RETURN_APPROACH(false, true),
    /** Entering the bay through its open door. */
    DOCKING(false, true),
    /** Clamps engaging; aboard again. */
    CLAMPED(true, false),
    /** Below 15% health: limping home at half speed. */
    DAMAGED(false, true),
    /** Out of battery or unable to reach its bay: inert, never repairs. */
    DISABLED_ADRIFT(false, false),
    /** Health 0: terminal until the bay fabricates a replacement. */
    DESTROYED(false, false),
    /** A powered bay retrieval line is hauling the inert drone back to its mouth. */
    RECOVERING(false, false),
    /** The repair committed; the sensor inspects the finished target before the tools stow. */
    VERIFYING(false, true);

    private final boolean docked;
    private final boolean flying;

    DroneState(boolean docked, boolean flying) {
        this.docked = docked;
        this.flying = flying;
    }

    /** @return whether the drone is in its cradle */
    public boolean docked() {
        return docked;
    }

    /** @return whether the drone is under its own power outside the cradle and spends battery */
    public boolean flying() {
        return flying;
    }

    /** @return whether the drone is out of its bay in any form, inert or not */
    public boolean away() {
        return !docked && this != DESTROYED;
    }

    /** @return whether it is flying home */
    public boolean homebound() {
        return this == RESUPPLY_RETURN || this == EMERGENCY_RECALL || this == RETURN_APPROACH || this == DAMAGED
                || this == DOCKING || this == RECOVERING;
    }
}
