package dev.voidcraft.model.damage;

import java.util.Objects;

/** Bounded, aggregate-only explanation of one pipeline stage. */
public record DamageStageReport(
        DamageStage stage,
        DamageStageStatus status,
        int energyIn,
        int energyOut,
        String detail) {

    public DamageStageReport {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(detail, "detail");
        if (energyIn < 0 || energyOut < 0 || detail.isBlank() || detail.length() > 160) {
            throw new IllegalArgumentException("damage stage report is outside its bounds");
        }
    }
}
