package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/** The final bounded server-authoritative velocity change applied to one entity. */
public record DecompressionEntityEffect(
        DecompressionEntityKey entity,
        DecompressionEntityCategory category,
        ModelVector velocityChangeModel,
        double nearestSourceDistanceMetres,
        int contributingSources) {

    public DecompressionEntityEffect {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(velocityChangeModel, "velocityChangeModel");
        if (!Double.isFinite(nearestSourceDistanceMetres) || nearestSourceDistanceMetres < 0.0) {
            throw new IllegalArgumentException("source distance must be finite and non-negative");
        }
        if (contributingSources <= 0) {
            throw new IllegalArgumentException("at least one source must contribute");
        }
    }
}
