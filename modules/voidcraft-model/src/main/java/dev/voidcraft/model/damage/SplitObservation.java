package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * Bounded 6-connected observation around a planned removal. Never mints a
 * {@link dev.voidcraft.model.ship.ShipKey}. {@link PartitionVerdict#INCONCLUSIVE}
 * is the supported safe deferral when VS 2.4.11 emits no identity-level split
 * (ADR-0005 D6, ADR-0008 D3, ADR-0010 D4).
 *
 * @param verdict connectivity observation
 * @param cellsVisited cells examined
 * @param visitBudget visit ceiling
 */
public record SplitObservation(PartitionVerdict verdict, int cellsVisited, int visitBudget) {

    public SplitObservation {
        Objects.requireNonNull(verdict, "verdict");
        if (cellsVisited < 0) {
            throw new IllegalArgumentException("cellsVisited must be >= 0");
        }
        if (visitBudget < 1) {
            throw new IllegalArgumentException("visitBudget must be >= 1");
        }
    }
}
