package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;

/**
 * One 8x8x8 block of ship-local cells: the unit of storage, dirtiness, and snapshotting.
 *
 * <p>Eight was chosen over sixteen so a region recompute is 512 cells rather than 4,096 — small
 * enough that a single block edit's local repair stays cheap, large enough that region metadata
 * does not dominate. The region grid floor-divides cell coordinates, so negative ship-local space
 * works without special cases.
 *
 * @param x the region's x index in region space
 * @param y the region's y index in region space
 * @param z the region's z index in region space
 */
public record RegionKey(int x, int y, int z) {

    /** Cells along one region edge. */
    public static final int SIZE = 8;

    /** Cells in one region. */
    public static final int CELLS = SIZE * SIZE * SIZE;

    /**
     * The region containing a cell.
     *
     * @param cell the ship-local cell
     * @return its region
     */
    public static RegionKey of(BlockCell cell) {
        return new RegionKey(
                Math.floorDiv(cell.x(), SIZE),
                Math.floorDiv(cell.y(), SIZE),
                Math.floorDiv(cell.z(), SIZE));
    }

    /**
     * A cell's index inside its region: {@code x + y*8 + z*64} over floor-modulo coordinates.
     *
     * @param cell the ship-local cell
     * @return the packed index, 0..511
     */
    public static int indexOf(BlockCell cell) {
        return Math.floorMod(cell.x(), SIZE)
                + Math.floorMod(cell.y(), SIZE) * SIZE
                + Math.floorMod(cell.z(), SIZE) * SIZE * SIZE;
    }

    /**
     * The cell at a packed index of this region.
     *
     * @param index the packed index, 0..511
     * @return the ship-local cell
     */
    public BlockCell cellAt(int index) {
        if (index < 0 || index >= CELLS) {
            throw new IllegalArgumentException("cell index out of range: " + index);
        }
        return new BlockCell(
                x * SIZE + (index % SIZE),
                y * SIZE + ((index / SIZE) % SIZE),
                z * SIZE + (index / (SIZE * SIZE)));
    }

    /**
     * This region displaced by whole regions.
     *
     * @param dx regions along x
     * @param dy regions along y
     * @param dz regions along z
     * @return the displaced region
     */
    public RegionKey offset(int dx, int dy, int dz) {
        return new RegionKey(x + dx, y + dy, z + dz);
    }

    @Override
    public String toString() {
        return "region(" + x + ", " + y + ", " + z + ")";
    }
}
