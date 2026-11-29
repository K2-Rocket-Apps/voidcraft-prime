package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageQueueMetrics;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Per-tick damage admission for one ship.
 *
 * <p>Three limits meet here, in this order:
 *
 * <ol>
 *   <li>the per-ship command rate, spent before any hull is read;
 *   <li>this ship's {@code commitUnitsPerTick}, where ADR-0002's forward-progress guarantee admits
 *       the tick's first plan even when it alone exceeds the budget;
 *   <li>the server-wide total, which the first plan of a tick also outranks, so that a ship cannot
 *       be starved by ships that happened to resolve earlier in the same tick.
 * </ol>
 *
 * <p>Admission order is the order plans were offered: {@code admittedPlans} is insertion-ordered
 * and is the plan-to-plan ordering rule inside one tick. There is no priority and no reordering.
 * The maximum-single-plan ceiling is not enforced here — a plan is bounded by construction at
 * resolve time, and {@link #admit} refuses one that is not.
 */
public final class DamageAdmission {

    private final DamageBudget budget;
    private final int maxResolvesPerTick;
    private final DamageWorkBudget server;
    private int unitsUsed;
    private int admitted;
    private int deferred;
    private int rateLimited;
    private int truncated;
    private int serverDeferred;
    private int resolveAttempts;
    private boolean firstPlanAdmitted;
    private final Map<Long, DamagePlan> admittedPlans = new LinkedHashMap<>();
    private final java.util.Set<Long> committedHitIds = new java.util.LinkedHashSet<>();

    /**
     * @param budget the ADR-0003 mutation row for this ship's tier
     * @param maxResolvesPerTick command-rate ceiling, at least one
     * @param server the server-wide total-work budget shared with every other ship
     */
    public DamageAdmission(DamageBudget budget, int maxResolvesPerTick, DamageWorkBudget server) {
        this.budget = Objects.requireNonNull(budget, "budget");
        this.server = Objects.requireNonNull(server, "server");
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
        truncated = 0;
        serverDeferred = 0;
        resolveAttempts = 0;
        firstPlanAdmitted = false;
        admittedPlans.clear();
        committedHitIds.clear();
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

    /** Counts one resolved plan that stopped early at the maximum-single-plan ceiling. */
    public void countTruncated() {
        truncated++;
    }

    /**
     * Admit a resolved plan, or defer it.
     *
     * @param plan the P7 plan
     * @return the plan, {@code BUDGET_DEFERRED}, or {@code SERVER_BUDGET_DEFERRED}
     */
    public DamageResult<DamagePlan> admit(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (plan.mutationUnits() > budget.maxSinglePlan()) {
            // Resolution bounds the plan, so reaching here means the resolver and the budget
            // disagree. Failing loudly beats committing a plan larger than the tier permits.
            throw new IllegalStateException(
                    "plan of " + plan.mutationUnits() + " units exceeds the tier maximum "
                            + budget.maxSinglePlan());
        }
        if (admitted == 0 && plan.kind() == DamageKind.CONTACT && !server.fits(plan.mutationUnits())) {
            serverDeferred++;
            server.countDeferred();
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.SERVER_BUDGET_DEFERRED, plan.ship()));
        }
        if (admitted == 0) {
            accept(plan);
            firstPlanAdmitted = true;
            return DamageResult.of(plan);
        }
        int next = Math.addExact(unitsUsed, plan.mutationUnits());
        if (next > budget.commitUnitsPerTick()) {
            deferred++;
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship()));
        }
        if (!server.fits(plan.mutationUnits())) {
            serverDeferred++;
            server.countDeferred();
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.SERVER_BUDGET_DEFERRED, plan.ship()));
        }
        accept(plan);
        return DamageResult.of(plan);
    }

    /**
     * Whether exactly this plan was admitted in the open tick.
     *
     * <p>Identity, not the hit id: the budget was charged against the plan that resolved, so a
     * different plan wearing the same hit id must not be able to commit on its admission.
     *
     * @param plan the plan offered to P8
     * @return true when this plan is the one that was admitted
     */
    public boolean isAdmitted(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        return plan.equals(admittedPlans.get(plan.hitId()));
    }

    /**
     * Whether this plan is the oldest admitted plan of the tick that has not committed yet.
     *
     * <p>Admission order is the commit order. Without this, committing a later plan first left the
     * earlier one to fail its own sequence check — after its budget had been charged and its
     * removals staged — so the work vanished with no fault anybody looked at.
     *
     * @param plan the plan offered to P8
     * @return true when nothing admitted before it is still pending
     */
    public boolean isNextToCommit(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        for (Map.Entry<Long, DamagePlan> entry : admittedPlans.entrySet()) {
            if (committedHitIds.contains(entry.getKey())) {
                continue;
            }
            return entry.getKey() == plan.hitId();
        }
        return false;
    }

    /**
     * Record that a plan committed, so the next admitted plan becomes committable.
     *
     * @param plan the committed plan
     */
    public void markCommitted(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        committedHitIds.add(plan.hitId());
    }

    /** Releases commit ordering after an admitted plan was refused by a fresh P8 precondition. */
    public void markDiscarded(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        committedHitIds.add(plan.hitId());
    }

    public DamageQueueMetrics metrics() {
        return new DamageQueueMetrics(
                admitted, unitsUsed, deferred, rateLimited, truncated, serverDeferred, firstPlanAdmitted);
    }

    public DamageBudget budget() {
        return budget;
    }

    public DamageWorkBudget serverBudget() {
        return server;
    }

    /**
     * Whether this tick's admitted units are past the tier's per-tick commit budget. Being past it
     * is a queue signal, not a refusal: only the forward-progress exception can get here.
     *
     * @return true when the tick is over its commit budget
     */
    public boolean overCommitBudget() {
        return unitsUsed > budget.commitUnitsPerTick();
    }

    private void accept(DamagePlan plan) {
        admitted++;
        unitsUsed = Math.addExact(unitsUsed, plan.mutationUnits());
        server.charge(plan.mutationUnits());
        admittedPlans.put(plan.hitId(), plan);
    }
}
