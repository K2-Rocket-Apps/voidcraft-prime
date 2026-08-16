package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;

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
        // Only the nearest maxCells can survive the cap, so the ball is never materialised. A
        // bounded max-heap keeps the best maxCells seen so far and evicts the rest as it goes:
        // the retained set is O(maxCells) instead of O((2r+1)^3), and the comparisons are made
        // against a distance key computed once per candidate rather than inside the comparator.
        PriorityQueue<Ranked> worst = new PriorityQueue<>(
                Math.min(maxCells, 64), RANK.reversed());
        for (int dz = -radiusCells; dz <= radiusCells; dz++) {
            for (int dy = -radiusCells; dy <= radiusCells; dy++) {
                for (int dx = -radiusCells; dx <= radiusCells; dx++) {
                    long distSq = (long) dx * dx + (long) dy * dy + (long) dz * dz;
                    if (distSq > radiusSq) {
                        continue;
                    }
                    Ranked candidate = new Ranked(distSq, centre.offset(dx, dy, dz));
                    if (worst.size() < maxCells) {
                        worst.add(candidate);
                    } else if (RANK.compare(candidate, worst.peek()) < 0) {
                        worst.poll();
                        worst.add(candidate);
                    }
                }
            }
        }
        List<Ranked> kept = new ArrayList<>(worst);
        kept.sort(RANK);
        List<BlockCell> cells = new ArrayList<>(kept.size());
        for (Ranked ranked : kept) {
            cells.add(ranked.cell());
        }
        return List.copyOf(cells);
    }

    private static final Comparator<Ranked> RANK = Comparator
            .comparingLong(Ranked::distSq)
            .thenComparingInt(ranked -> ranked.cell().x())
            .thenComparingInt(ranked -> ranked.cell().y())
            .thenComparingInt(ranked -> ranked.cell().z());

    private record Ranked(long distSq, BlockCell cell) {
    }
}
