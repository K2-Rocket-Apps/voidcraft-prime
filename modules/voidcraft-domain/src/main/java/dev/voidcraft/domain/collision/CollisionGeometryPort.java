package dev.voidcraft.domain.collision;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;

/** Resident geometry on the game thread. Chunk ownership alone is never evidence of geometry. */
@CalledOn(ThreadRole.GAME)
public interface CollisionGeometryPort {
    /** Limit for reconstructing one old sample. Larger edits remain valid edits. */
    int MAX_REMOVAL_HISTORY = 128;

    enum Shape { EMPTY, FULL_CELL, PARTIAL, UNAVAILABLE }

    record Cell(Shape shape, int stateId) { }

    /**
     * Intersections between the query and resident sections that may have physical cells. An adapter may clip a
     * region further to where cells can be physical (for example below a column's highest non-air block), never
     * away from one. Unloaded, too large, or incomplete queries return a fault.
     */
    ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int sectionLimit);

    Cell terrainCell(DimensionKey dimension, BlockCell cell);

    /** Current motion/geometry generation for this incarnation, or zero when it is unavailable. */
    long motionGeneration(ShipHandle ship);

    /**
     * True only for a nonempty, uninterrupted sequence of confirmed damage removals since this sample.
     * A stale sample is still unusable. Unknown changes must retain the normal recovery safeguards.
     */
    default boolean onlyHullRemovalsSince(ShipHandle ship, long generation) {
        return false;
    }

    /** Complete list of full cells from one confirmed damage cut begun strictly after capture.
     * Empty on any uncertainty, including other edits, partial shapes and unknown ordering.
     */
    default List<BlockCell> removedFullCells(ShipHandle ship, long generation, long capturedNanos) {
        return List.of();
    }

    Cell hullCell(ShipHandle ship, BlockCell cell);
}
