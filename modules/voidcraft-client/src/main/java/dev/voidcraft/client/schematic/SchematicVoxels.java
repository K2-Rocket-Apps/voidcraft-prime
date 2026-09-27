package dev.voidcraft.client.schematic;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Objects;

/**
 * A ship's blocks on a dense grid over its extent: which cells are occupied, and which system each
 * occupied cell belongs to.
 *
 * <p>A byte per cell rather than a set of cells, because the schematic asks "is there a block
 * beside this one" six times for every block it draws; an array index answers that in a few
 * nanoseconds where a hash lookup of a boxed cell costs an allocation and a probe. The grid is
 * capped at {@link #MAX_CELLS}, so the largest one is a quarter of a megabyte.
 */
public final class SchematicVoxels {

    /** The largest extent a grid is built for, in cells. */
    public static final int MAX_CELLS = 262_144;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();

    private final BlockRegion extent;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final byte[] cells;
    private int occupied;

    /**
     * An empty grid over an extent.
     *
     * @param extent the ship's block extent
     * @throws IllegalArgumentException when the extent holds more than {@link #MAX_CELLS} cells
     */
    public SchematicVoxels(BlockRegion extent) {
        this.extent = Objects.requireNonNull(extent, "extent");
        long volume = volumeOf(extent);
        if (volume > MAX_CELLS) {
            throw new IllegalArgumentException("extent of " + volume + " cells exceeds " + MAX_CELLS);
        }
        this.sizeX = extent.max().x() - extent.min().x() + 1;
        this.sizeY = extent.max().y() - extent.min().y() + 1;
        this.sizeZ = extent.max().z() - extent.min().z() + 1;
        this.cells = new byte[(int) volume];
    }

    /**
     * @param extent a block extent
     * @return how many cells it holds
     */
    public static long volumeOf(BlockRegion extent) {
        Objects.requireNonNull(extent, "extent");
        return (long) (extent.max().x() - extent.min().x() + 1) * (extent.max().y() - extent.min().y() + 1)
                * (extent.max().z() - extent.min().z() + 1);
    }

    /** @return the extent the grid covers */
    public BlockRegion extent() {
        return extent;
    }

    /** @return the grid's size along x, in cells */
    public int sizeX() {
        return sizeX;
    }

    /** @return the grid's size along y, in cells */
    public int sizeY() {
        return sizeY;
    }

    /** @return the grid's size along z, in cells */
    public int sizeZ() {
        return sizeZ;
    }

    /** @return how many cells hold a block */
    public int occupiedCount() {
        return occupied;
    }

    /**
     * Records a block by its index in the grid, the order a scan visits cells in: x slowest, z
     * fastest.
     *
     * @param index the cell's index, from 0 to the grid's volume
     * @param family the system the block belongs to
     */
    public void set(int index, SchematicPalette.Family family) {
        Objects.requireNonNull(family, "family");
        if (cells[index] == 0) {
            occupied++;
        }
        cells[index] = (byte) (family.ordinal() + 1);
    }

    /**
     * Records a block at a ship-local cell.
     *
     * @param cell the cell, inside the extent
     * @param family the system the block belongs to
     */
    public void set(BlockCell cell, SchematicPalette.Family family) {
        Objects.requireNonNull(cell, "cell");
        set(index(cell.x() - extent.min().x(), cell.y() - extent.min().y(), cell.z() - extent.min().z()), family);
    }

    /**
     * The cell a scan index names.
     *
     * @param index an index from 0 to the grid's volume
     * @return the ship-local cell
     */
    public BlockCell cellAt(int index) {
        int x = index / (sizeY * sizeZ);
        int rest = index - x * sizeY * sizeZ;
        int y = rest / sizeZ;
        int z = rest - y * sizeZ;
        return new BlockCell(extent.min().x() + x, extent.min().y() + y, extent.min().z() + z);
    }

    /**
     * Whether another grid holds the same blocks, of the same systems, over the same extent: what a
     * rescan checks before it rebuilds anything.
     *
     * @param other the other grid, or {@code null}
     * @return whether the two are cell for cell the same
     */
    public boolean sameAs(SchematicVoxels other) {
        return other != null && extent.equals(other.extent) && java.util.Arrays.equals(cells, other.cells);
    }

    /** @return how many cells the grid holds, occupied or not */
    public int volume() {
        return cells.length;
    }

    /**
     * @param x a grid x, from 0
     * @param y a grid y
     * @param z a grid z
     * @return whether the cell holds a block; false outside the grid
     */
    public boolean occupied(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return false;
        }
        return cells[index(x, y, z)] != 0;
    }

    /**
     * @param x a grid x, from 0
     * @param y a grid y
     * @param z a grid z
     * @return the family of the block there, or null for an empty cell or one outside the grid
     */
    public SchematicPalette.Family familyAt(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return null;
        }
        byte value = cells[index(x, y, z)];
        return value == 0 ? null : FAMILIES[value - 1];
    }

    private int index(int x, int y, int z) {
        return (x * sizeY + y) * sizeZ + z;
    }
}
