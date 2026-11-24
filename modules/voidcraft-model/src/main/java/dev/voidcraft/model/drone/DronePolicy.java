package dev.voidcraft.model.drone;

/**
 * When the scheduler may launch, spec section 13.
 */
public enum DronePolicy {
    /** Launch only with no hostile evidence; keep the behaviour's battery reserve. */
    SAFE,
    /** As SAFE, and also launch under fire for tiers 1 to 3. */
    NORMAL,
    /** Launch for every tier under fire, and spend the battery down to {@link #EMERGENCY_RESERVE_PERCENT}. */
    EMERGENCY;

    /** The reserve an EMERGENCY launch keeps. */
    public static final int EMERGENCY_RESERVE_PERCENT = 10;

    /**
     * @param tier the task's tier
     * @param hostileEvidence whether the ship has hostile evidence now
     * @return whether this policy launches for it
     */
    public boolean permits(RepairPriorityTier tier, boolean hostileEvidence) {
        if (!hostileEvidence) {
            return true;
        }
        return switch (this) {
            case SAFE -> false;
            case NORMAL -> tier.rank() <= RepairPriorityTier.LIFE_SUPPORT_COOLING.rank();
            case EMERGENCY -> true;
        };
    }

    /**
     * @param behaviourReservePercent the configured reserve
     * @return the reserve a launch under this policy keeps
     */
    public int reservePercent(int behaviourReservePercent) {
        return this == EMERGENCY ? Math.min(EMERGENCY_RESERVE_PERCENT, behaviourReservePercent)
                : behaviourReservePercent;
    }
}
