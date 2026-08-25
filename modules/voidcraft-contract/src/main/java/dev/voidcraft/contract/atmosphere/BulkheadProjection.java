package dev.voidcraft.contract.atmosphere;

import java.util.Objects;

/** Entitled-client summary of one recent powered bulkhead decision. */
public record BulkheadProjection(
        long componentId,
        int cellX,
        int cellY,
        int cellZ,
        String controlMode,
        boolean open,
        String outcome,
        int demandWatts,
        int servedWatts) {

    public BulkheadProjection {
        Objects.requireNonNull(controlMode, "controlMode");
        Objects.requireNonNull(outcome, "outcome");
        if (componentId <= 0L || demandWatts < 0 || servedWatts < 0 || servedWatts > demandWatts) {
            throw new IllegalArgumentException("bulkhead identity or watts are invalid");
        }
    }
}
