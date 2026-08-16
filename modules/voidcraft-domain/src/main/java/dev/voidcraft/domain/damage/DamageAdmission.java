package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageQueueMetrics;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Per-tick damage admission. The first plan of a tick is admitted even when it exceeds the hard
 * limit; later plans that would exceed it are deferred and must be re-resolved (ADR-0002 D7).
 */
public final class DamageAdmission {

    private final DamageBudget budget;
    private final int maxResolvesPerTick;
    private int unitsUsed;
    private int admitted;
    private int deferred;
    private int rateLimited;
    private int resolveAttempts;
    private boolean firstPlanAdmitted;
    private final Set<Long> admittedHitIds = new LinkedHashSet<>();

    /**
     * @param budget the per-tick mutation budget
     * @param maxResolvesPerTick command-rate ceiling, at least one
     */
    public DamageAdmission(DamageBudget budget, int maxResolvesPerTick) {
        this.budget = Objects.requireNonNull(budget, "budget");
        if (maxResolvesPerTick < 1) {
            throw new IllegalArgumentException("maxResolvesPerTick must be >= 1");
        }
        this.maxResolvesPerTick = maxResolvesPerTick;
    }

    public void beginTick() {
        unitsUsed = 0;
        admitted = 0;
        deferred = 0;
        rateLimited = 0;
        resolveAttempts = 0;
        firstPlanAdmitted = false;
        admittedHitIds.clear();
    }

    /**
     * Consume one resolve attempt against the per-tick command rate.
     *
     * @param ship the incarnation, for the fault
     * @return empty on success, or {@code RATE_LIMITED}
     */
    public DamageResult<Boolean> tryResolve(ShipHandle ship) {
        Objects.requireNonNull(ship, "ship");
        if (resolveAttempts >= maxResolvesPerTick) {
            rateLimited++;
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.RATE_LIMITED, ship));
        }
        resolveAttempts++;
        return DamageResult.of(Boolean.TRUE);
    }

    /**
     * Admit a resolved plan, or defer it.
     *
     * @param plan the P7 plan
     * @return the plan, or {@code BUDGET_DEFERRED}
     */
    public DamageResult<DamagePlan> admit(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (admitted == 0) {
            accept(plan);
            firstPlanAdmitted = true;
            return DamageResult.of(plan);
        }
        int next = Math.addExact(unitsUsed, plan.mutationUnits());
        if (next > budget.hardLimit()) {
            deferred++;
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship()));
        }
        accept(plan);
        return DamageResult.of(plan);
    }

    public boolean wasAdmitted(long hitId) {
        return admittedHitIds.contains(hitId);
    }

    public DamageQueueMetrics metrics() {
        return new DamageQueueMetrics(admitted, unitsUsed, deferred, rateLimited, firstPlanAdmitted);
    }

    public DamageBudget budget() {
        return budget;
    }

    public boolean overSoftLimit() {
        return unitsUsed > budget.softLimit();
    }

    private void accept(DamagePlan plan) {
        admitted++;
        unitsUsed = Math.addExact(unitsUsed, plan.mutationUnits());
        admittedHitIds.add(plan.hitId());
    }
}
