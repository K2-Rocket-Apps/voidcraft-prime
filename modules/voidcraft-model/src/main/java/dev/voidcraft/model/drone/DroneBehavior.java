package dev.voidcraft.model.drone;

import java.util.Objects;

/**
 * One ship's dispatch settings: the DRONES tab's AUTO, PRIORITY SETTINGS and BEHAVIOR SETTINGS.
 *
 * @param auto whether the scheduler launches on its own
 * @param policy the threat policy
 * @param tierMask which tiers auto dispatch serves, one bit per {@link RepairPriorityTier}
 * @param launchWeight the least tier weight that launches a drone on its own (spec section 12)
 * @param backlog how many open tasks launch a drone for a task below the weight
 * @param reservePercent the battery a launch keeps for the trip home
 */
public record DroneBehavior(
        boolean auto, DronePolicy policy, int tierMask, int launchWeight, int backlog, int reservePercent) {

    /** The most tasks a backlog threshold may name. */
    public static final int MAX_BACKLOG = 128;

    /** Auto on, NORMAL, every tier, tier 6 alone needs a backlog of 4, 25% reserve. */
    public static final DroneBehavior DEFAULT =
            new DroneBehavior(true, DronePolicy.NORMAL, RepairPriorityTier.ALL_TIERS_MASK, 2, 4, 25);

    public DroneBehavior {
        Objects.requireNonNull(policy, "policy");
        if (!valid(tierMask, launchWeight, backlog, reservePercent)) {
            throw new IllegalArgumentException("drone behaviour out of range");
        }
    }

    /**
     * @return whether these settings are in range, so a station command can refuse instead of throwing
     */
    public static boolean valid(int tierMask, int launchWeight, int backlog, int reservePercent) {
        return (tierMask & ~RepairPriorityTier.ALL_TIERS_MASK) == 0 && launchWeight >= 1 && launchWeight <= 6
                && backlog >= 1 && backlog <= MAX_BACKLOG && reservePercent >= DronePolicy.EMERGENCY_RESERVE_PERCENT
                && reservePercent <= 90;
    }

    /**
     * @param tier a tier
     * @return whether auto dispatch serves it
     */
    public boolean serves(RepairPriorityTier tier) {
        return (tierMask & tier.bit()) != 0;
    }

    public DroneBehavior withAuto(boolean value) {
        return new DroneBehavior(value, policy, tierMask, launchWeight, backlog, reservePercent);
    }

    public DroneBehavior withTierMask(int mask) {
        return new DroneBehavior(auto, policy, mask, launchWeight, backlog, reservePercent);
    }
}
