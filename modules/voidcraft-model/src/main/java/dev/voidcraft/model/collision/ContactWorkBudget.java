package dev.voidcraft.model.collision;

import java.util.Objects;

/**
 * The crush work one contact patch authorizes, shared by both bodies (Issue #646, A3).
 *
 * <p>Plan section 5.1: one episode, one energy reservoir. A later solver asks for work on A and on B together; the
 * budget grants the pair only when the sum fits, so the same joule can never be awarded to A and to B, and no solver
 * can spend more than the ledger authorized. How the work is <i>divided</i> between the ships is C2/C4's (plan section
 * 5.3), not a mass ratio here. Several patches of one body each have their own budget; summing them is C4 #671's
 * constrained-solver question, not this class's.
 *
 * @param authorized the authorized work, whole joules
 */
public record ContactWorkBudget(Joules authorized) {

    public ContactWorkBudget {
        Objects.requireNonNull(authorized, "authorized");
    }

    /** The answer to a request. */
    public sealed interface Assignment permits Granted, OverBudget {
    }

    /**
     * @param toA work assigned to A
     * @param toB work assigned to B
     * @param unassigned what is left of the budget
     */
    public record Granted(Joules toA, Joules toB, Joules unassigned) implements Assignment {
    }

    /**
     * Nothing was assigned.
     *
     * @param requestedA what was asked for A
     * @param requestedB what was asked for B
     * @param authorized the budget
     */
    public record OverBudget(Joules requestedA, Joules requestedB, Joules authorized) implements Assignment {
    }

    /**
     * Assign work to both bodies, all or nothing.
     *
     * @param toA work asked for A
     * @param toB work asked for B
     * @return {@link Granted} when {@code toA + toB <= authorized}, else {@link OverBudget}
     */
    public Assignment assign(Joules toA, Joules toB) {
        Objects.requireNonNull(toA, "toA");
        Objects.requireNonNull(toB, "toB");
        long a = toA.value();
        long b = toB.value();
        long limit = authorized.value();
        if (a > limit || b > limit - a) {
            return new OverBudget(toA, toB, authorized);
        }
        return new Granted(toA, toB, new Joules(limit - a - b));
    }
}
