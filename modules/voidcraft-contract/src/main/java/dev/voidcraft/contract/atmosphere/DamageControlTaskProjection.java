package dev.voidcraft.contract.atmosphere;

import java.util.Objects;

/** Entitled-client localized damage-control task hook. */
public record DamageControlTaskProjection(
        String kind, int cellX, int cellY, int cellZ, double severity) {

    public DamageControlTaskProjection {
        Objects.requireNonNull(kind, "kind");
        if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("task severity must be in [0, 1]");
        }
    }
}
