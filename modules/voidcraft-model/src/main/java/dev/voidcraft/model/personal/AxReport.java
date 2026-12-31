package dev.voidcraft.model.personal;

import dev.voidcraft.model.space.WorldPoint;
import java.util.UUID;

/** One terminal engine outcome. Positions belong to the current ship frame. */
public record AxReport(UUID shooter, dev.voidcraft.model.space.DimensionKey dimension, long ship,
        AxProfile profile, WorldPoint entry, WorldPoint last,
        int damaged, int destroyed, int shield, int field, int armor, int components,
        boolean disconnected, boolean collapsed, boolean through, boolean refused, int queued, int depth) {
}
