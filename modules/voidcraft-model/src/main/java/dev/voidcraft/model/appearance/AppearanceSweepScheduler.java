package dev.voidcraft.model.appearance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Runs every player's pending sweep within one shared budget a tick, taking turns.
 *
 * <p>The budget is the server's, not each player's: two players restyling at once share it, so the cost of the
 * feature never grows with how many people use it at the same time. Each tick the sweeps are visited in turn, each
 * given an equal share of what is left, and a sweep that finishes early leaves its share to the others.
 *
 * @param <K> who owns a sweep (a player)
 */
public final class AppearanceSweepScheduler<K> {

    /** The most cells all sweeps together may visit in one tick. */
    public static final int CELLS_PER_TICK = 16_384;

    /** The most blocks all sweeps together may change in one tick. */
    public static final int CHANGES_PER_TICK = 2_048;

    private final int cellsPerTick;
    private final int changesPerTick;
    private final Map<K, AppearanceSweep> sweeps = new LinkedHashMap<>();

    /** A scheduler with the default budget. */
    public AppearanceSweepScheduler() {
        this(CELLS_PER_TICK, CHANGES_PER_TICK);
    }

    /**
     * @param cellsPerTick the most cells to visit a tick
     * @param changesPerTick the most blocks to change a tick
     */
    public AppearanceSweepScheduler(int cellsPerTick, int changesPerTick) {
        if (cellsPerTick <= 0 || changesPerTick <= 0) {
            throw new IllegalArgumentException("budgets must be positive");
        }
        this.cellsPerTick = cellsPerTick;
        this.changesPerTick = changesPerTick;
    }

    /**
     * @param owner who asked
     * @return whether that owner already has a sweep running
     */
    public boolean busy(K owner) {
        return sweeps.containsKey(owner);
    }

    /**
     * Queues a sweep. One owner has at most one.
     *
     * @param owner who asked
     * @param sweep the sweep
     * @return false when the owner already has one running, which is left alone
     */
    public boolean submit(K owner, AppearanceSweep sweep) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(sweep, "sweep");
        return sweeps.putIfAbsent(owner, sweep) == null;
    }

    /**
     * Drops an owner's sweep, finished or not.
     *
     * @param owner who asked
     * @return the sweep, or null when there was none
     */
    public AppearanceSweep cancel(K owner) {
        return sweeps.remove(owner);
    }

    /** @return how many sweeps are pending */
    public int pending() {
        return sweeps.size();
    }

    /**
     * Runs one tick of work.
     *
     * @param actions the cell action for each owner's sweep; an owner whose action is null is cancelled
     * @param finished told about every sweep that finished this tick, after it is removed
     */
    public void tick(Function<K, AppearanceSweep.CellAction> actions, BiConsumer<K, AppearanceSweep> finished) {
        Objects.requireNonNull(actions, "actions");
        Objects.requireNonNull(finished, "finished");
        int cellsLeft = cellsPerTick;
        int changesLeft = changesPerTick;
        List<K> order = new ArrayList<>(sweeps.keySet());
        int remaining = order.size();
        for (K owner : order) {
            AppearanceSweep sweep = sweeps.get(owner);
            AppearanceSweep.CellAction action = actions.apply(owner);
            if (action == null) {
                sweeps.remove(owner);
                remaining--;
                continue;
            }
            int cellShare = Math.max(1, cellsLeft / remaining);
            int changeShare = Math.max(1, changesLeft / remaining);
            int before = sweep.changed();
            int visited = sweep.step(Math.min(cellShare, cellsLeft), Math.min(changeShare, changesLeft), action);
            cellsLeft -= visited;
            changesLeft -= sweep.changed() - before;
            remaining--;
            if (sweep.done()) {
                sweeps.remove(owner);
                finished.accept(owner, sweep);
            }
            if (cellsLeft <= 0 || changesLeft <= 0) {
                break;
            }
        }
        // Whoever went first this tick goes last next tick, so no one sweep is always served first.
        if (!sweeps.isEmpty()) {
            K first = sweeps.keySet().iterator().next();
            if (order.indexOf(first) == 0) {
                AppearanceSweep moved = sweeps.remove(first);
                sweeps.put(first, moved);
            }
        }
    }
}
