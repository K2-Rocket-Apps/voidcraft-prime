package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/** One real open pressure path producing a localized decompression effect. */
public record DecompressionSource(
        ConnectionId connection,
        ConnectionKind kind,
        ModelPoint position,
        CompartmentId highPressureCompartment,
        Optional<CompartmentId> lowPressureCompartment,
        boolean vacuum,
        int areaCells,
        double pressureGradientPascals,
        double severity) {

    public DecompressionSource {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(highPressureCompartment, "highPressureCompartment");
        Objects.requireNonNull(lowPressureCompartment, "lowPressureCompartment");
        if (areaCells <= 0) {
            throw new IllegalArgumentException("area must be positive, got " + areaCells);
        }
        if (!Double.isFinite(pressureGradientPascals) || pressureGradientPascals < 0.0) {
            throw new IllegalArgumentException("pressure gradient must be finite and non-negative");
        }
        if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("severity must be in [0, 1], got " + severity);
        }
    }
}
