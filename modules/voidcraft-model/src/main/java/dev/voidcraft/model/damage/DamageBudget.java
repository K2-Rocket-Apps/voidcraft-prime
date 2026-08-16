package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * Per-tick damage mutation budget for one ship, in ADR-0003's mutation units.
 *
 * <p>The two numbers are different limits and are enforced at different stages:
 *
 * <ul>
 *   <li>{@code maxSinglePlan} bounds <em>one</em> resolved plan. A walk that would exceed it stops
 *       and the plan is marked truncated; no plan is ever larger than this.
 *   <li>{@code commitUnitsPerTick} bounds the <em>sum</em> of the plans admitted in one tick.
 *       ADR-0002's forward-progress guarantee admits the first plan of a tick even when it alone
 *       exceeds this; later plans that would exceed it are deferred and must be re-resolved.
 * </ul>
 *
 * <p>ADR-0003 deliberately sets {@code maxSinglePlan} larger than {@code commitUnitsPerTick}, so
 * that the forward-progress guarantee is reachable and testable. The inverted ordering is refused.
 *
 * @param commitUnitsPerTick sum of admitted plans in one tick
 * @param maxSinglePlan ceiling on one resolved plan
 */
public record DamageBudget(int commitUnitsPerTick, int maxSinglePlan) {

    public DamageBudget {
        if (commitUnitsPerTick < 1 || maxSinglePlan < commitUnitsPerTick) {
            throw new IllegalArgumentException(
                    "invalid damage budget " + commitUnitsPerTick + "/" + maxSinglePlan);
        }
    }

    public static DamageBudget of(int commitUnitsPerTick, int maxSinglePlan) {
        return new DamageBudget(commitUnitsPerTick, maxSinglePlan);
    }

    /**
     * The ADR-0003 mutation row for a tier.
     *
     * @param tier the scale tier
     * @return that tier's commit-units-per-tick and maximum single plan
     */
    public static DamageBudget forTier(DamageTier tier) {
        Objects.requireNonNull(tier, "tier");
        return switch (tier) {
            case S -> of(64, 96);
            case L -> of(192, 384);
            case M -> of(320, 640);
            case FLEET -> of(256, 512);
        };
    }
}
