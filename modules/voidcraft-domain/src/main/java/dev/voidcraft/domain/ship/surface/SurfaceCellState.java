package dev.voidcraft.domain.ship.surface;

/**
 * What the hull surface index (Issue #661) knows of one ship-local cell. Occupancy is the whole cell
 * ({@link dev.voidcraft.domain.ship.SectionMasks}): an occupied cell holds a non-air block whose real collision shape
 * lies somewhere inside it and may be smaller (a slab, a slope) or empty (a torch). An unread cell is
 * {@link #UNKNOWN}, never empty.
 */
public enum SurfaceCellState {
    /** Air, or no block at all. */
    EMPTY,
    /** Occupied, and face to face with air proven connected to the space outside the hull. */
    EXTERIOR,
    /** Occupied, and proven not face to face with outside air: every air neighbour is enclosed. */
    INTERIOR,
    /** Occupied, but whether it touches outside air is not yet proven either way. */
    OCCUPIED_EXPOSURE_UNKNOWN,
    /** Not read: its section has not been scanned, or is not resident. */
    UNKNOWN;

    /** @return whether a block is known to stand in the cell */
    public boolean occupied() {
        return this == EXTERIOR || this == INTERIOR || this == OCCUPIED_EXPOSURE_UNKNOWN;
    }
}
