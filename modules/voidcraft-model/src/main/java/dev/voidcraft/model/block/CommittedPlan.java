package dev.voidcraft.model.block;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Proof that one plan committed, in full, at a named tick.
 *
 * <p>There is no partial outcome and no "committed 2 of 3" count that could differ from the plan's
 * own size, because ADR-0002 admits a plan whole or defers it whole. This value exists so the
 * causal journal can be keyed on a plan that actually landed rather than on a resolution record
 * that only says one was attempted.
 *
 * @param plan the plan's identity
 * @param ship the incarnation it committed against
 * @param tick the tick its phase P8 ran in
 * @param mutationCount how many mutations it contained
 */
public record CommittedPlan(PlanId plan, ShipHandle ship, TickStamp tick, int mutationCount) {

    public CommittedPlan {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        if (mutationCount <= 0) {
            throw new IllegalArgumentException("a committed plan changed at least one cell, got " + mutationCount);
        }
    }
}
