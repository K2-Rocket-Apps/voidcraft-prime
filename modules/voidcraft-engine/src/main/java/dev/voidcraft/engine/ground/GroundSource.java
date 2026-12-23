package dev.voidcraft.engine.ground;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Optional;

/**
 * The natural ground, read only and frozen for the step. Any thread may ask, and the same question gets the same
 * answer for as long as the step runs.
 */
public interface GroundSource {

    /** What is known of a cell. */
    GroundState state(int x, int y, int z);

    /** The number of a cell's row in the region's material table, or 0 for a cell that is not solid. */
    int material(int x, int y, int z);

    /**
     * Whether the section with this number (cell number divided by 16) may hold anything solid, or cells that are not
     * known yet. A source that knows of empty sections says no for them, and none of their cells is asked for.
     */
    default boolean maybeSolid(int sectionX, int sectionY, int sectionZ) {
        return true;
    }

    /** The fluid in a cell, or empty. */
    default Optional<BlockTypeId> fluid(int x, int y, int z) {
        return Optional.empty();
    }

    /** How high the fluid stands in a cell, 0 to 1. */
    default double fluidHeight(int x, int y, int z) {
        return 0.0;
    }

    /** What the section with this number (cell number divided by 16) says of its fluid. */
    default GroundWater water(int sectionX, int sectionY, int sectionZ) {
        return GroundWater.NONE;
    }

    /** Open space: nothing solid anywhere. */
    static GroundSource space() {
        return new GroundSource() {
            @Override
            public GroundState state(int x, int y, int z) {
                return GroundState.EMPTY;
            }

            @Override
            public int material(int x, int y, int z) {
                return 0;
            }

            @Override
            public boolean maybeSolid(int sectionX, int sectionY, int sectionZ) {
                return false;
            }
        };
    }
}
