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
     * How many cells the ball actually contains.
     *
     * <p>The candidate sweep is {@code (2r+1)³} integer tests, but the ball is smaller — 17077
     * cells at radius 16 against 35937 candidates. The pipeline compares this against how many
     * cells it was allowed to sample, so that a hit whose geometry was clipped by the scan cap can
     * say so instead of reporting a complete resolve.
     *
     * @param radiusCells inclusive integer radius, at least zero
     * @return the number of cells satisfying {@code dx²+dy²+dz² <= r²}
     */
    public static long ballCellCount(int radiusCells) {
        if (radiusCells < 0) {
            throw new IllegalArgumentException("blast radius must not be negative, got " + radiusCells);
        }
        long radiusSq = (long) radiusCells * (long) radiusCells;
        long count = 0L;
        for (int dz = -radiusCells; dz <= radiusCells; dz++) {
            for (int dy = -radiusCells; dy <= radiusCells; dy++) {
                for (int dx = -radiusCells; dx <= radiusCells; dx++) {
                    if ((long) dx * dx + (long) dy * dy + (long) dz * dz <= radiusSq) {
                        count++;
                    }
                }
            }
        }
        return count;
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

    /**
     * Cells inside one band of the ball, nearest first, hard-capped at {@code maxCells}.
     *
     * @param centre the blast origin cell
     * @param radiusCells the blast's radius; the band must lie inside its ball
     * @param shell the band
     * @param maxCells the hard cap, at least one
     * @return the band's cells in the ball's rank order, never longer than {@code maxCells}
     */
    public static List<BlockCell> cells(BlockCell centre, int radiusCells, BlastShell shell, int maxCells) {
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(shell, "shell");
        if (radiusCells < 0 || !shell.fitsRadius(radiusCells)) {
            throw new IllegalArgumentException("shell " + shell + " is outside radius " + radiusCells);
        }
        if (maxCells < 1) {
            throw new IllegalArgumentException("max cells must be at least 1, got " + maxCells);
        }
        PriorityQueue<Ranked> worst = new PriorityQueue<>(Math.min(maxCells, 64), RANK.reversed());
        for (int dz = -radiusCells; dz <= radiusCells; dz++) {
            for (int dy = -radiusCells; dy <= radiusCells; dy++) {
                for (int dx = -radiusCells; dx <= radiusCells; dx++) {
                    long distSq = (long) dx * dx + (long) dy * dy + (long) dz * dz;
                    if (!shell.contains(distSq)) {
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

    /**
     * How many cells one band holds.
     *
     * @param shell the band
     * @return the number of integer offsets whose squared distance is in the band
     */
    public static long shellCellCount(BlastShell shell) {
        Objects.requireNonNull(shell, "shell");
        int radius = (int) Math.ceil(Math.sqrt(shell.outerDistSq()));
        long count = 0L;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    if (shell.contains((long) dx * dx + (long) dy * dy + (long) dz * dz)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /**
     * Cuts a ball into consecutive bands, nearest first, each holding at most {@code maxCells} cells, so that a
     * pulse over one band samples all of it under a scan cap of {@code maxCells}. Bands are cut on whole squared
     * distances, so two cells at the same distance are always in the same band; a single distance holding more
     * than {@code maxCells} cells (only possible for a scan cap of a few hundred or less) becomes a band of its own,
     * which a pulse then samples only in part. Deterministic: the same radius and cap give the same bands.
     *
     * @param radiusCells inclusive integer radius, at least zero
     * @param maxCells the scan cap each band must fit, at least one
     * @return the bands, covering every squared distance {@code 0..radius²} exactly once
     */
    public static List<BlastShell> shells(int radiusCells, int maxCells) {
        if (radiusCells < 0) {
            throw new IllegalArgumentException("blast radius must not be negative, got " + radiusCells);
        }
        if (maxCells < 1) {
            throw new IllegalArgumentException("max cells must be at least 1, got " + maxCells);
        }
        int radiusSq = radiusCells * radiusCells;
        long[] perDistSq = new long[radiusSq + 1];
        for (int dz = -radiusCells; dz <= radiusCells; dz++) {
            for (int dy = -radiusCells; dy <= radiusCells; dy++) {
                for (int dx = -radiusCells; dx <= radiusCells; dx++) {
                    int distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq <= radiusSq) {
                        perDistSq[distSq]++;
                    }
                }
            }
        }
        List<BlastShell> shells = new ArrayList<>();
        int inner = 0;
        long held = 0L;
        for (int distSq = 0; distSq <= radiusSq; distSq++) {
            long here = perDistSq[distSq];
            if (held > 0 && held + here > maxCells) {
                shells.add(new BlastShell(inner, distSq - 1));
                inner = distSq;
                held = 0L;
            }
            held += here;
        }
        shells.add(new BlastShell(inner, radiusSq));
        return List.copyOf(shells);
    }

    private static final Comparator<Ranked> RANK = Comparator
            .comparingLong(Ranked::distSq)
            .thenComparingInt(ranked -> ranked.cell().x())
            .thenComparingInt(ranked -> ranked.cell().y())
            .thenComparingInt(ranked -> ranked.cell().z());

    private record Ranked(long distSq, BlockCell cell) {
    }
}
