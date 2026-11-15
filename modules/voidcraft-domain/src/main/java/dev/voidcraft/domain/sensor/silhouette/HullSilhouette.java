package dev.voidcraft.domain.sensor.silhouette;

import java.util.BitSet;
import java.util.Objects;

/**
 * A hull's exterior shell at one coarse resolution (ADR-0134): which cells of a small grid, laid over the hull's
 * extent, hold structure that can be reached from outside. Never anything inside: a room, a deck or an interior wall
 * that no straight path of empty cells from outside reaches is not in it.
 *
 * <p>The grid's longest axis is at most its {@linkplain #resolution() resolution} cells, and its cell is the same size
 * along every axis, so the shell keeps the hull's proportions. It carries no scale: how big the hull is stays the
 * size band's to say. Immutable.
 *
 * @param sizeX cells along the ship's x axis, 1 to {@link #MAX_RESOLUTION}
 * @param sizeY cells along y
 * @param sizeZ cells along z
 * @param shell the occupied shell cells, bit {@code (x * sizeY + y) * sizeZ + z}
 */
public record HullSilhouette(int sizeX, int sizeY, int sizeZ, BitSet shell) {

    /** The finest grid a silhouette is built at: 32 cells along the longest axis, the {@code DEEP} resolution. */
    public static final int MAX_RESOLUTION = 32;

    public HullSilhouette {
        requireSize(sizeX, "sizeX");
        requireSize(sizeY, "sizeY");
        requireSize(sizeZ, "sizeZ");
        Objects.requireNonNull(shell, "shell");
        if (shell.length() > sizeX * sizeY * sizeZ) {
            throw new IllegalArgumentException("shell bit " + (shell.length() - 1) + " is outside the grid");
        }
        shell = (BitSet) shell.clone();
    }

    private static void requireSize(int size, String name) {
        if (size < 1 || size > MAX_RESOLUTION) {
            throw new IllegalArgumentException(name + " must be 1 to " + MAX_RESOLUTION + ": " + size);
        }
    }

    /** @return the shell, a copy */
    @Override
    public BitSet shell() {
        return (BitSet) shell.clone();
    }

    /** @return cells along the longest axis */
    public int resolution() {
        return Math.max(sizeX, Math.max(sizeY, sizeZ));
    }

    /** @return how many cells the shell holds */
    public int cells() {
        return shell.cardinality();
    }

    /**
     * @param x a cell
     * @param y a cell
     * @param z a cell
     * @return whether that cell is in the shell; false outside the grid
     */
    public boolean occupied(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return false;
        }
        return shell.get(index(x, y, z));
    }

    int index(int x, int y, int z) {
        return (x * sizeY + y) * sizeZ + z;
    }
}
