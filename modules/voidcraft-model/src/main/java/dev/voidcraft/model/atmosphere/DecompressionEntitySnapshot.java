package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/** One bounded server query result expressed entirely in ship-local space. */
public record DecompressionEntitySnapshot(
        DecompressionEntityKey key,
        DecompressionEntityCategory category,
        ModelPoint position,
        double effectiveMassKilograms,
        boolean obstructed) {

    public DecompressionEntitySnapshot {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(position, "position");
        if (!Double.isFinite(effectiveMassKilograms) || effectiveMassKilograms <= 0.0) {
            throw new IllegalArgumentException(
                    "effective mass must be finite and positive, got " + effectiveMassKilograms);
        }
    }
}
