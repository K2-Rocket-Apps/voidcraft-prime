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
    enum Shape { EMPTY, FULL_CELL, PARTIAL, UNAVAILABLE }

    record Cell(Shape shape, int stateId) { }

    /**
     * Intersections between the query and resident sections that may have physical cells. An adapter may clip a
     * region further to where cells can be physical (for example below a column's highest non-air block), never
     * away from one. Unloaded, too large, or incomplete queries return a fault.
     */
    ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int sectionLimit);

    Cell terrainCell(DimensionKey dimension, BlockCell cell);

    /**
     * The highest cell of a terrain column that is not air: every cell above it reads {@link Shape#EMPTY}. An adapter
     * that does not know, or whose column is not resident, answers {@link Integer#MAX_VALUE}, and the column is read
     * cell by cell as before.
     *
     * @param dimension the world
     * @param x block x
     * @param z block z
     * @return the highest non-air cell's y, or {@link Integer#MAX_VALUE}
     */
    default int terrainColumnTop(DimensionKey dimension, int x, int z) {
        return Integer.MAX_VALUE;
    }

    /**
     * {@link #terrainColumnTop} for every column of an area at once, so an adapter finds each chunk once rather
     * than once a column.
     *
     * @param dimension the world
     * @param columns the area; only its {@code x} and {@code z} matter
     * @param tops filled at {@code (x - min x) * (z span) + (z - min z)}, at least as long as the area has columns
     */
    default void terrainColumnTops(DimensionKey dimension, BlockRegion columns, int[] tops) {
        int width = columns.max().z() - columns.min().z() + 1;
        for (int x = columns.min().x(); x <= columns.max().x(); x++) {
            for (int z = columns.min().z(); z <= columns.max().z(); z++) {
                tops[(x - columns.min().x()) * width + z - columns.min().z()] = terrainColumnTop(dimension, x, z);
            }
        }
    }

    /** Current motion/geometry generation for this incarnation, or zero when it is unavailable. */
    long motionGeneration(ShipHandle ship);

    Cell hullCell(ShipHandle ship, BlockCell cell);
}
