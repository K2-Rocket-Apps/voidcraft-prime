package dev.voidcraft.model.block;

/**
 * The identity of one atomic mutation plan.
 *
 * <p>ADR-0002 requires phase P8 to journal an outcome only for a plan that actually committed, and
 * to require "the exact committed plan id" rather than inferring success from a P7 resolution
 * record. This is that id.
 *
 * @param value the identity, positive and unique within a server run
 */
public record PlanId(long value) {

    public PlanId {
        if (value <= 0L) {
            throw new IllegalArgumentException("plan id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "plan#" + value;
    }
}
