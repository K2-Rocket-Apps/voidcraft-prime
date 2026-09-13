package dev.voidcraft.domain.targeting;

import java.util.Objects;
import java.util.Optional;

/**
 * A designation that produced a solution, or the reason it did not.
 *
 * <p>Always one or the other, on the same principle as {@code KnowledgeOutcome}: a silent empty
 * result would make "Tactical is not entitled to that subsystem" indistinguishable from "the
 * contact decayed", and those need different things from an operator.
 *
 * @param solution the solution, present when the designation resolved
 * @param refusal why it did not, present otherwise
 */
public record TargetSelection(Optional<TargetSolution> solution, Optional<TargetRefusal> refusal) {

    public TargetSelection {
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(refusal, "refusal");
        if (solution.isPresent() == refusal.isPresent()) {
            throw new IllegalArgumentException(
                    "a selection is either a solution or a refusal, never both or neither");
        }
    }

    /**
     * A resolved designation.
     *
     * @param solution the solution
     * @return the selection
     */
    public static TargetSelection of(TargetSolution solution) {
        return new TargetSelection(Optional.of(solution), Optional.empty());
    }

    /**
     * A refused designation.
     *
     * @param refusal the reason
     * @return the selection
     */
    public static TargetSelection refused(TargetRefusal refusal) {
        return new TargetSelection(Optional.empty(), Optional.of(refusal));
    }

    /** @return true when a solution was produced */
    public boolean resolved() {
        return solution.isPresent();
    }
}
