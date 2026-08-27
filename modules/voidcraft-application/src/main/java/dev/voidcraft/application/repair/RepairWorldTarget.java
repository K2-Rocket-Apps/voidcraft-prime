package dev.voidcraft.application.repair;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/** Server-resolved world position of a repair task's ship-local target. */
public record RepairWorldTarget(DimensionKey dimension, WorldPoint point) {

    public RepairWorldTarget {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(point, "point");
    }
}
