package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * The server-configured limits the damage pipeline runs under.
 *
 * <p>Every bound the pipeline enforces is a field here rather than a constant in the resolver, so
 * an operator can tighten a server without a code change and so a test can prove that each limit
 * is the thing doing the work. The ranges below are the balance boundaries of Issue #23: values
 * outside them are refused at construction rather than producing an unbounded resolve.
 *
 * <p>Ownership and protection policy is server configuration too, and it is not on this record
 * because it is behaviour rather than a number: see {@link ProtectionPolicy}, which the pipeline
 * holds. A caller never hands the pipeline a per-hit verdict.
 *
 * @param tier the scale tier whose ADR-0003 mutation row applies
 * @param maxBlastRadiusCells largest blast radius that may be enumerated, 0..{@value #RADIUS_CEILING}
 * @param partitionVisitBudget cells the split observation may visit, 1..{@value #PARTITION_CEILING}
 * @param maxResolvesPerShipPerTick per-ship command rate, 1..{@value #RATE_CEILING}
 * @param serverUnitsPerTick total mutation units all ships may commit in one tick
 */
public record DamageConfig(
        DamageTier tier,
        int maxBlastRadiusCells,
        int partitionVisitBudget,
        int maxResolvesPerShipPerTick,
        int serverUnitsPerTick) {

    /**
     * Hard ceiling on a configurable blast radius. A radius of 16 enumerates {@code (2*16+1)³ =
     * 35937} candidate cells; anything larger stops being a bounded prototype whatever the
     * mutation budget says.
     */
    public static final int RADIUS_CEILING = 16;

    /** Hard ceiling on the split observation's visit budget. */
    public static final int PARTITION_CEILING = 4096;

    /** Hard ceiling on per-ship resolves per tick. */
    public static final int RATE_CEILING = 64;

    public DamageConfig {
        Objects.requireNonNull(tier, "tier");
        if (maxBlastRadiusCells < 0 || maxBlastRadiusCells > RADIUS_CEILING) {
            throw new IllegalArgumentException(
                    "max blast radius must be 0.." + RADIUS_CEILING + ", got " + maxBlastRadiusCells);
        }
        if (partitionVisitBudget < 1 || partitionVisitBudget > PARTITION_CEILING) {
            throw new IllegalArgumentException(
                    "partition visit budget must be 1.." + PARTITION_CEILING
                            + ", got " + partitionVisitBudget);
        }
        if (maxResolvesPerShipPerTick < 1 || maxResolvesPerShipPerTick > RATE_CEILING) {
            throw new IllegalArgumentException(
                    "resolves per tick must be 1.." + RATE_CEILING + ", got " + maxResolvesPerShipPerTick);
        }
        DamageBudget budget = DamageBudget.forTier(tier);
        if (serverUnitsPerTick < budget.maxSinglePlan()) {
            // A server total below one tier's largest single plan would make forward progress
            // impossible: the first plan of a tick could never be admitted anywhere.
            throw new IllegalArgumentException(
                    "server units per tick " + serverUnitsPerTick
                            + " is below the tier's maximum single plan " + budget.maxSinglePlan());
        }
    }

    /**
     * The default configuration for a tier: the ADR-0019 D5 numbers.
     *
     * @param tier the scale tier
     * @return radius 16, visit budget 256, 8 resolves per ship per tick, 8 tier plans of server work
     */
    public static DamageConfig defaults(DamageTier tier) {
        Objects.requireNonNull(tier, "tier");
        return new DamageConfig(tier, 16, 256, 8, DamageBudget.forTier(tier).maxSinglePlan() * 8);
    }

    /**
     * This tier's ADR-0003 mutation row.
     *
     * @return the budget
     */
    public DamageBudget budget() {
        return DamageBudget.forTier(tier);
    }
}
