package dev.voidcraft.model.space;

import java.util.Objects;

/**
 * An inclusive box of ship-local block cells.
 *
 * <p>Every bulk block read in the Ship API takes one of these rather than a collection of cells,
 * so the cost of a query is visible in its argument. {@link #cellCount()} is computed once at
 * construction, which is what lets a port refuse an oversized request before touching the world
 * instead of discovering the size while walking it.
 *
 * @param min the inclusive minimum corner
 * @param max the inclusive maximum corner
 * @param cellCount the number of cells the region covers
 */
public record BlockRegion(BlockCell min, BlockCell max, long cellCount) {

    public BlockRegion {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException("region minimum " + min + " exceeds maximum " + max
                    + "; use BlockRegion.between to normalise corners");
        }
        long expected = spanCount(min, max);
        if (cellCount != expected) {
            throw new IllegalArgumentException(
                    "cellCount " + cellCount + " does not match the region's " + expected + " cells");
        }
    }

    /**
     * Build a region from two corners in either order.
     *
     * @param a one corner
     * @param b the opposite corner
     * @return the region covering both corners and everything between them
     */
    public static BlockRegion between(BlockCell a, BlockCell b) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        BlockCell min = new BlockCell(
                Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
        BlockCell max = new BlockCell(
                Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
        return new BlockRegion(min, max, spanCount(min, max));
    }

    /**
     * The region covering exactly one cell.
     *
     * @param cell the cell
     * @return a single-cell region
     */
    public static BlockRegion of(BlockCell cell) {
        return between(cell, cell);
    }

    /**
     * Whether a cell falls inside this region.
     *
     * @param cell the cell to test
     * @return true when the cell is within the inclusive bounds
     */
    public boolean contains(BlockCell cell) {
        return cell.x() >= min.x() && cell.x() <= max.x()
                && cell.y() >= min.y() && cell.y() <= max.y()
                && cell.z() >= min.z() && cell.z() <= max.z();
    }

    private static long spanCount(BlockCell min, BlockCell max) {
        long sx = (long) max.x() - min.x() + 1L;
        long sy = (long) max.y() - min.y() + 1L;
        long sz = (long) max.z() - min.z() + 1L;
        try {
            return Math.multiplyExact(Math.multiplyExact(sx, sy), sz);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(
                    "block region spanning " + sx + "x" + sy + "x" + sz + " cells cannot be counted", overflow);
        }
    }
}
