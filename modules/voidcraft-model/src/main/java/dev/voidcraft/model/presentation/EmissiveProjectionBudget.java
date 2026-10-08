package dev.voidcraft.model.presentation;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Which cells a server tick may write when committed appearance changed.
 *
 * <p>The comparison is against bands already presented. Unchanged cells are not written. A cell
 * that left the plan is included so the block can be returned to dark. The returned list is
 * capped so one ship with thousands of conduits cannot set a block for every one of them in a
 * single tick.
 */
public final class EmissiveProjectionBudget {

    /** Block-state writes one ship may spend on emissive presentation in one server tick. */
    public static final int PER_TICK = 32;

    private EmissiveProjectionBudget() {
    }

    /** What one attempted block write did. */
    public enum CellWrite {
        /** The block now shows the band, or it is not a reactor core or power conduit. */
        APPLIED,
        /** The chunk is not loaded. The cell stays pending and does not spend the budget. */
        UNLOADED,
        /** The world refused the write. Stop and retry this cell next tick. */
        FAILED
    }

    /**
     * Cells to write, in cell order, capped.
     *
     * <p>A cell in {@code desired} is included when its band differs from {@code presented}
     * (absent counts as 0). A cell in {@code presented} that {@code desired} no longer names is
     * included so the caller can write band 0 and drop it.
     *
     * @param presented bands already written, absent cells count as band 0
     * @param desired bands the committed plan wants
     * @param budget how many cells to return; zero returns nothing
     * @return the cells to write, never more than {@code budget}
     */
    public static List<BlockCell> changes(
            Map<BlockCell, Integer> presented, Map<BlockCell, Integer> desired, int budget) {
        Objects.requireNonNull(presented, "presented");
        Objects.requireNonNull(desired, "desired");
        if (budget < 0) {
            throw new IllegalArgumentException("budget must not be negative, got " + budget);
        }
        List<BlockCell> cells = new ArrayList<>(desired.keySet());
        for (BlockCell cell : presented.keySet()) {
            if (!desired.containsKey(cell)) {
                cells.add(cell);
            }
        }
        cells.sort(Comparator.comparingInt(BlockCell::x)
                .thenComparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z));
        List<BlockCell> changed = new ArrayList<>();
        for (BlockCell cell : cells) {
            if (changed.size() == budget) {
                break;
            }
            int want = desired.getOrDefault(cell, 0);
            int have = presented.getOrDefault(cell, 0);
            if (want != have) {
                changed.add(cell);
            }
        }
        return List.copyOf(changed);
    }

    /**
     * Applies a write queue up to {@code budget} successful writes.
     *
     * <p>An unloaded cell moves to the back and does not spend budget. One full rotation of
     * unloaded cells stops, so a ship whose dirty cells are all unloaded does not spin. A failed
     * write is put back at the front and {@link Drain#blocked()} is true.
     *
     * @param queue cells still waiting, mutated
     * @param budget how many applied writes to attempt
     * @param apply the world write
     * @return what was applied, and whether a failed write stopped the drain
     */
    public static Drain drain(
            ArrayDeque<BlockCell> queue, int budget, Function<BlockCell, CellWrite> apply) {
        Objects.requireNonNull(queue, "queue");
        Objects.requireNonNull(apply, "apply");
        if (budget < 0) {
            throw new IllegalArgumentException("budget must not be negative, got " + budget);
        }
        List<BlockCell> applied = new ArrayList<>();
        int skipped = 0;
        int pending = queue.size();
        boolean blocked = false;
        while (applied.size() < budget && skipped < pending && !queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            switch (apply.apply(cell)) {
                case APPLIED -> applied.add(cell);
                case UNLOADED -> {
                    queue.addLast(cell);
                    skipped++;
                }
                case FAILED -> {
                    queue.addFirst(cell);
                    blocked = true;
                    return new Drain(List.copyOf(applied), true);
                }
                default -> throw new IllegalStateException("unhandled write result");
            }
        }
        return new Drain(List.copyOf(applied), blocked);
    }

    /**
     * The cells a drain applied, and whether a failed write stopped it.
     *
     * @param applied cells whose write returned {@link CellWrite#APPLIED}
     * @param blocked true when a {@link CellWrite#FAILED} put the cell back and stopped the drain
     */
    public record Drain(List<BlockCell> applied, boolean blocked) {
    }
}
