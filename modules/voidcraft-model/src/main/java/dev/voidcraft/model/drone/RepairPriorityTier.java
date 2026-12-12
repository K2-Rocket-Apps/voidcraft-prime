package dev.voidcraft.model.drone;

/**
 * The scheduler's six priority tiers, spec section 12, most urgent first.
 */
public enum RepairPriorityTier {
    HULL_BREACH_ATMOSPHERE(1),
    CRITICAL_POWER(2),
    LIFE_SUPPORT_COOLING(3),
    PROPULSION(4),
    OTHER_STRUCTURAL(5),
    WEAPONS_SENSORS_NONESSENTIAL(6);

    /** Every tier enabled. */
    public static final int ALL_TIERS_MASK = 0b11_1111;

    private final int rank;

    RepairPriorityTier(int rank) {
        this.rank = rank;
    }

    /** @return 1 (most urgent) to 6 */
    public int rank() {
        return rank;
    }

    /** @return the launch weight: 6 for tier 1 down to 1 for tier 6 */
    public int weight() {
        return 7 - rank;
    }

    /** @return this tier's bit in a priority mask */
    public int bit() {
        return 1 << (rank - 1);
    }
}
