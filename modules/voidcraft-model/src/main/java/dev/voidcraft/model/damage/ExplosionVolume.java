package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Bounded blast occupancy: integer Euclidean ball of cells about a centre.
 *
 * <p>A cell is included when {@code dx² + dy² + dz² <= radius²}. Radius zero is the centre
 * alone. Cells are ordered by distance-squared, then x, y, z, so two walks of the same centre
 * and radius are identical. Chebyshev cubes were rejected: they over-include corners and hide
 * the budget cost of a real blast.
 */
public final class ExplosionVolume {

    private ExplosionVolume() {
    }

    /**
     * How many integer cells the cube that contains the ball would visit while enumerating.
     *
     * <p>The walk is {@code (2r+1)³} even though the ball is smaller. A radius whose cube exceeds
     * the pipeline's enumeration bound is {@code INVALID_HIT} rather than an unbounded scan.
     *
     * @param radiusCells inclusive integer radius, at least zero
     * @return {@code (2r+1)³}
     */
    public static long enumerationCells(int radiusCells) {
        if (radiusCells < 0) {
            throw new IllegalArgumentException("blast radius must not be negative, got " + radiusCells);
        }
        long edge = (2L * radiusCells) + 1L;
        return Math.multiplyExact(Math.multiplyExact(edge, edge), edge);
    }

    /**
     * Cells inside the ball, hard-capped at {@code maxCells}.
     *
     * @param centre the blast origin cell
     * @param radiusCells inclusive integer radius, at least zero
     * @param maxCells the hard cap, at least one
     * @return the included cells, never longer than {@code maxCells}
     */
    public static List<BlockCell> cells(BlockCell centre, int radiusCells, int maxCells) {
        Objects.requireNonNull(centre, "centre");
        if (radiusCells < 0) {
            throw new IllegalArgumentException("blast radius must not be negative, got " + radiusCells);
        }
        if (maxCells < 1) {
            throw new IllegalArgumentException("max cells must be at least 1, got " + maxCells);
        }
        long radiusSq = (long) radiusCells * (long) radiusCells;
        List<BlockCell> found = new ArrayList<>();
        for (int dz = -radiusCells; dz <= radiusCells; dz++) {
            for (int dy = -radiusCells; dy <= radiusCells; dy++) {
                for (int dx = -radiusCells; dx <= radiusCells; dx++) {
                    long distSq = (long) dx * dx + (long) dy * dy + (long) dz * dz;
                    if (distSq <= radiusSq) {
                        found.add(centre.offset(dx, dy, dz));
                    }
                }
            }
        }
        found.sort(Comparator
                .comparingLong((BlockCell cell) -> distSq(centre, cell))
                .thenComparingInt(BlockCell::x)
                .thenComparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z));
        if (found.size() > maxCells) {
            return List.copyOf(found.subList(0, maxCells));
        }
        return List.copyOf(found);
    }

    private static long distSq(BlockCell centre, BlockCell cell) {
        long dx = (long) cell.x() - centre.x();
        long dy = (long) cell.y() - centre.y();
        long dz = (long) cell.z() - centre.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
