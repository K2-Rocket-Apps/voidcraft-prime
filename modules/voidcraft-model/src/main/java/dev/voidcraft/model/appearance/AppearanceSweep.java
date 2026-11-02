package dev.voidcraft.model.appearance;

import dev.voidcraft.model.space.BlockCell;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * One request's walk over its selection, nearest cell first, a bounded number of cells at a time.
 *
 * <p>A large selection is never applied in one tick. Each {@link #step} visits at most the cells it is given and
 * changes at most the blocks it is given, and the sweep remembers where it stopped, so the server spreads a big
 * restyle over as many ticks as it needs and never stalls. The sweep stops early once it has changed as many
 * blocks as the request's limit allows.
 */
public final class AppearanceSweep {

    /** Decides one cell. */
    @FunctionalInterface
    public interface CellAction {

        /**
         * @param x the cell's x
         * @param y the cell's y
         * @param z the cell's z
         * @return what happened there
         */
        CellOutcome visit(int x, int y, int z);
    }

    private final BlockCell anchor;
    private final int[] offsets;
    private final int limit;
    private final Map<CellOutcome, Integer> tally = new EnumMap<>(CellOutcome.class);
    private int cursor;
    private int changed;

    /**
     * @param selection the cells to walk
     * @param limit the most blocks to change, or 0 for no limit
     */
    public AppearanceSweep(AppearanceSelection selection, int limit) {
        Objects.requireNonNull(selection, "selection");
        if (limit < 0) {
            throw new IllegalArgumentException("limit must not be negative");
        }
        this.anchor = selection.anchor();
        this.offsets = selection.orderedOffsets();
        this.limit = limit;
        for (CellOutcome outcome : CellOutcome.values()) {
            tally.put(outcome, 0);
        }
    }

    /**
     * Visits cells until the budget runs out, the selection is finished, or the limit is reached.
     *
     * @param cellBudget the most cells to visit
     * @param changeBudget the most blocks to change
     * @param action what to do at each cell
     * @return how many cells were visited
     */
    public int step(int cellBudget, int changeBudget, CellAction action) {
        Objects.requireNonNull(action, "action");
        int visited = 0;
        int changedHere = 0;
        while (!done() && visited < cellBudget && changedHere < changeBudget) {
            int packed = offsets[cursor++];
            CellOutcome outcome = Objects.requireNonNull(action.visit(
                    anchor.x() + AppearanceSelection.offsetX(packed),
                    anchor.y() + AppearanceSelection.offsetY(packed),
                    anchor.z() + AppearanceSelection.offsetZ(packed)), "outcome");
            tally.merge(outcome, 1, Integer::sum);
            visited++;
            if (outcome == CellOutcome.CHANGED) {
                changed++;
                changedHere++;
            }
        }
        return visited;
    }

    /** @return whether every cell has been visited or the limit reached */
    public boolean done() {
        return cursor >= offsets.length || (limit > 0 && changed >= limit);
    }

    /** @return how many cells the selection holds */
    public int size() {
        return offsets.length;
    }

    /** @return how many cells have been visited */
    public int visited() {
        return cursor;
    }

    /** @return how many blocks have changed */
    public int changed() {
        return changed;
    }

    /**
     * @param outcome an outcome
     * @return how many visited cells ended that way
     */
    public int count(CellOutcome outcome) {
        return tally.get(Objects.requireNonNull(outcome, "outcome"));
    }

    /** @return the fraction of the walk done, 0..1 */
    public double progress() {
        if (done()) {
            return 1.0;
        }
        return offsets.length == 0 ? 1.0 : cursor / (double) offsets.length;
    }
}
