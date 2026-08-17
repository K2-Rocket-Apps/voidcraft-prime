package dev.voidcraft.domain.space;

import dev.voidcraft.model.space.TransitionId;
import java.util.List;
import java.util.Objects;

/**
 * What a recovery pass did to the transitions it found unsettled (ADR-0025 D7).
 *
 * <p>Every unsettled transition resolves one way or the other, and the split is decided by stage
 * alone: a prepared one rolls back because nothing moved, a committed one settles because
 * something did. There is no third outcome and no transition left in flight, which is the property
 * that makes running recovery on every boot safe.
 *
 * @param rolledBack transitions that were prepared and are now rolled back
 * @param settled transitions that were committed and are now settled
 */
public record TransitionRecoveryReport(
        List<TransitionId> rolledBack, List<TransitionId> settled) {

    public TransitionRecoveryReport {
        rolledBack = List.copyOf(Objects.requireNonNull(rolledBack, "rolledBack"));
        settled = List.copyOf(Objects.requireNonNull(settled, "settled"));
    }

    /** @return how many transitions this pass resolved */
    public int resolved() {
        return rolledBack.size() + settled.size();
    }
}
