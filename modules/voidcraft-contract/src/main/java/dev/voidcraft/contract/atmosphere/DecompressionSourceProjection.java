package dev.voidcraft.contract.atmosphere;

import java.util.Objects;

/** Entitled-client summary of one active pressure path. */
public record DecompressionSourceProjection(
        long connectionId,
        String kind,
        int cellX,
        int cellY,
        int cellZ,
        boolean vacuum,
        int areaCells,
        double pressureGradientPascals,
        double severity) {

    public DecompressionSourceProjection {
        Objects.requireNonNull(kind, "kind");
        if (connectionId <= 0L || areaCells <= 0) {
            throw new IllegalArgumentException("connection id and area must be positive");
        }
        if (!Double.isFinite(pressureGradientPascals) || pressureGradientPascals < 0.0
                || !Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("source pressure or severity is invalid");
        }
    }
}
