package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Emergency breach field arithmetic (ADR-0148 D3): how long a field takes to form, in what order its cells fill,
 * what a hit takes from it, and when it reads as failing. Pure and engine-agnostic.
 *
 * <p><b>Formation is a projection, then a spread.</b> Energy leaves the responsible emitter, travels over the hull
 * to the hole at {@link #PROJECTION_BLOCKS_PER_TICK} blocks a tick (capped at {@link #MAX_PROJECTION_TICKS}), and then
 * fills the opening from the cell it arrived at, outward across the hole's own cells. The server holds the field open
 * (no collision, no seal) until the last cell has filled; the client draws exactly that schedule.
 *
 * <p><b>The seal comes first</b> (2026-11-03): when a hole reaches one of her rooms, the cells that hold the air in
 * ({@link BreachSealPlan#seal()}) are filled first, and the field holds as soon as they have; the rest of the hole is
 * then patched outward from the seal. Only the seal counts against an emitter's containment
 * ({@link HullFieldTuning#breachCellsPerCluster()}); the whole field is bounded by {@link #cellLimit}.
 */
public final class BreachFieldMath {

    /** How fast the projection crosses the hull: 40 blocks a second. */
    public static final double PROJECTION_BLOCKS_PER_TICK = 2.0;

    /** The longest the projection may take: 0.6 s. */
    public static final int MAX_PROJECTION_TICKS = 12;

    /** The shortest spread across an opening: 0.3 s. */
    public static final int MIN_SPREAD_TICKS = 6;

    /** The longest spread across an opening: 0.7 s. */
    public static final int MAX_SPREAD_TICKS = 14;

    /** The most cells one field holds, seal and fill together: what one field's state carries to a client. */
    public static final int MAX_FIELD_CELLS = 384;

    /**
     * The ceiling the original three classes keep (ADR-0148): 96 cells. ADR-0174 raises {@link #MAX_FIELD_CELLS}
     * to 384 for a strategic emitter's 384-cell seal and leaves every light, standard and capital field as it was.
     */
    public static final int ORIGINAL_MAX_FIELD_CELLS = 96;

    /** How many times its containment a field may hold in cells once its seal is in. */
    public static final int FILL_MULTIPLE = 4;

    /** Below this share of its integrity a field reads as unstable. */
    public static final double UNSTABLE_FRACTION = 0.35;

    /** Ticks a field may go unpowered before it collapses. */
    public static final int UNPOWERED_GRACE_TICKS = 40;

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private BreachFieldMath() {
    }

    /**
     * Ticks the projection takes to reach the hole.
     *
     * @param pathBlocks the length of the path over the hull from the emitter to the hole, in blocks
     * @return ticks, at least 1, at most {@link #MAX_PROJECTION_TICKS}
     */
    public static int projectionTicks(double pathBlocks) {
        if (!Double.isFinite(pathBlocks) || pathBlocks <= 0.0) {
            return 1;
        }
        return (int) Math.max(1, Math.min(MAX_PROJECTION_TICKS, Math.ceil(pathBlocks / PROJECTION_BLOCKS_PER_TICK)));
    }

    /**
     * Ticks the spread takes across an opening of this many cells.
     *
     * @param cells the hole's cell count
     * @return ticks, in {@code [MIN_SPREAD_TICKS, MAX_SPREAD_TICKS]}
     */
    public static int spreadTicks(int cells) {
        return Math.max(MIN_SPREAD_TICKS, Math.min(MAX_SPREAD_TICKS, MIN_SPREAD_TICKS + Math.max(0, cells) / 2));
    }

    /**
     * The order a field fills its cells in: each cell's tick offset into the spread, by its distance across the hole
     * from the cell the projection arrived at.
     *
     * <p>Distances are taken over the hole's own cells (face-adjacent steps). A cell not connected to the arrival cell
     * through the hole (a cluster that merged two openings) is given the latest offset, so it still fills.
     *
     * @param cells the hole
     * @param arrival where the projection reached it; must be one of {@code cells}
     * @param spreadTicks how long the spread takes
     * @return each cell's offset, in {@code [0, spreadTicks]}, in iteration order of {@code cells}
     */
    public static Map<BlockCell, Integer> spreadDelays(
            Collection<BlockCell> cells, BlockCell arrival, int spreadTicks) {
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(arrival, "arrival");
        Set<BlockCell> hole = new HashSet<>(cells);
        if (!hole.contains(arrival)) {
            throw new IllegalArgumentException("arrival " + arrival + " is not in the hole");
        }
        Map<BlockCell, Integer> steps = new LinkedHashMap<>();
        Deque<BlockCell> queue = new ArrayDeque<>();
        steps.put(arrival, 0);
        queue.add(arrival);
        int furthest = 0;
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            int step = steps.get(cell);
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (hole.contains(next) && !steps.containsKey(next)) {
                    steps.put(next, step + 1);
                    furthest = Math.max(furthest, step + 1);
                    queue.addLast(next);
                }
            }
        }
        Map<BlockCell, Integer> delays = new LinkedHashMap<>();
        int span = Math.max(0, spreadTicks);
        for (BlockCell cell : cells) {
            Integer step = steps.get(cell);
            if (step == null) {
                delays.put(cell, span);
            } else {
                delays.put(cell, furthest == 0 ? 0 : (int) Math.round((double) step * span / furthest));
            }
        }
        return delays;
    }

    /**
     * The order a field fills its cells in when it has a seal: the seal first, spreading from the arrival cell over
     * the seal's own cells within {@code sealTicks}, then the fill, spreading outward from the seal over the next
     * {@code fillTicks}.
     *
     * @param seal the cells that hold the air in, non-empty
     * @param fill the rest of the hole
     * @param arrival where the projection reached the seal; must be one of {@code seal}
     * @param sealTicks how long the seal's spread takes
     * @param fillTicks how long the fill's spread takes after it
     * @return each cell's offset: the seal's in {@code [0, sealTicks]}, the fill's in
     *     {@code (sealTicks, sealTicks + fillTicks]}
     */
    public static Map<BlockCell, Integer> sealThenFillDelays(Collection<BlockCell> seal, Collection<BlockCell> fill,
            BlockCell arrival, int sealTicks, int fillTicks) {
        Objects.requireNonNull(seal, "seal");
        Objects.requireNonNull(fill, "fill");
        Map<BlockCell, Integer> delays = new LinkedHashMap<>(spreadDelays(seal, arrival, sealTicks));
        if (fill.isEmpty()) {
            return delays;
        }
        Set<BlockCell> rest = new HashSet<>(fill);
        rest.removeAll(delays.keySet());
        Map<BlockCell, Integer> steps = new LinkedHashMap<>();
        Deque<BlockCell> queue = new ArrayDeque<>(delays.keySet());
        for (BlockCell cell : delays.keySet()) {
            steps.put(cell, 0);
        }
        int furthest = 1;
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            int step = steps.get(cell);
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (rest.contains(next) && !steps.containsKey(next)) {
                    steps.put(next, step + 1);
                    furthest = Math.max(furthest, step + 1);
                    queue.addLast(next);
                }
            }
        }
        int base = Math.max(0, sealTicks);
        int span = Math.max(1, fillTicks);
        for (BlockCell cell : fill) {
            if (delays.containsKey(cell)) {
                continue;
            }
            Integer step = steps.get(cell);
            int offset = step == null ? span : Math.max(1, (int) Math.round((double) step * span / furthest));
            delays.put(cell, base + offset);
        }
        return delays;
    }

    /**
     * The most cells one field of a class may hold, its seal and the fill after it.
     *
     * @param tuning the emitter's class
     * @return {@link #FILL_MULTIPLE} times its containment, at most {@link #MAX_FIELD_CELLS}
     */
    public static int cellLimit(HullFieldTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        int ceiling = tuning.grade().aboveCapital() ? MAX_FIELD_CELLS : ORIGINAL_MAX_FIELD_CELLS;
        return Math.max(tuning.breachCellsPerCluster(),
                Math.min(ceiling, FILL_MULTIPLE * tuning.breachCellsPerCluster()));
    }

    /**
     * The cell of a hole nearest a point: where a projection arrives.
     *
     * @param cells the hole, non-empty
     * @param x the point, model space
     * @param y the point, model space
     * @param z the point, model space
     * @return the nearest cell; ties go to the first in iteration order
     */
    public static BlockCell nearestCell(List<BlockCell> cells, double x, double y, double z) {
        Objects.requireNonNull(cells, "cells");
        if (cells.isEmpty()) {
            throw new IllegalArgumentException("a hole has at least one cell");
        }
        BlockCell best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (BlockCell cell : cells) {
            double dx = cell.x() + 0.5 - x;
            double dy = cell.y() + 0.5 - y;
            double dz = cell.z() + 0.5 - z;
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = cell;
            }
        }
        return best;
    }

    /**
     * What a field takes from a hit.
     *
     * @param integrity its integrity
     * @param incoming energy that reached it
     * @return energy absorbed, at most both
     */
    public static int absorb(int integrity, int incoming) {
        if (integrity <= 0 || incoming <= 0) {
            return 0;
        }
        return Math.min(integrity, incoming);
    }

    /**
     * The phase a field that is up reads as.
     *
     * @param integrity its integrity
     * @param maximum its full integrity
     * @return {@link BreachFieldPhase#STABLE}, {@link BreachFieldPhase#UNSTABLE}, or
     *     {@link BreachFieldPhase#COLLAPSED} at zero
     */
    public static BreachFieldPhase upPhaseOf(int integrity, int maximum) {
        if (integrity <= 0) {
            return BreachFieldPhase.COLLAPSED;
        }
        if (maximum > 0 && integrity < maximum * UNSTABLE_FRACTION) {
            return BreachFieldPhase.UNSTABLE;
        }
        return BreachFieldPhase.STABLE;
    }

    /**
     * The coarse band of a field's integrity, for the hull and the wire.
     *
     * @param integrity its integrity
     * @param maximum its full integrity
     * @return the band
     */
    public static HullFieldBand bandOf(int integrity, int maximum) {
        return PolarizationMath.bandOf(integrity, maximum);
    }

    /**
     * What an emitter draws for the fields it holds.
     *
     * @param tuning its class
     * @param forming fields it is projecting
     * @param holding fields it is holding up
     * @return watts
     */
    public static int containmentWatts(HullFieldTuning tuning, int forming, int holding) {
        Objects.requireNonNull(tuning, "tuning");
        return tuning.containmentWatts() * (3 * Math.max(0, forming) + Math.max(0, holding));
    }

    /**
     * Whether a hole's seal fits under a class's containment.
     *
     * @param cells the seal's cell count
     * @param tuning the best class covering it
     * @return true when one field can span it
     */
    public static boolean fits(int cells, HullFieldTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        return cells > 0 && cells <= tuning.breachCellsPerCluster();
    }
}
