package dev.voidcraft.model.hazard;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** Immutable retained state for one active hazard in ship-local block space. */
public record HazardState(
        HazardKind kind, BlockCell cell, double severity, String causeRef, TickStamp changedAt) {

    public HazardState {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(changedAt, "changedAt");
        if (!Double.isFinite(severity) || severity <= 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("hazard severity must be in (0, 1], got " + severity);
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
    }
}
