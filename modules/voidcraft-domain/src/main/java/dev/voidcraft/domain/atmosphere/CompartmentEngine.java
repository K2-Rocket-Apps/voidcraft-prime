package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.space.BlockCell;

/**
 * One compartment-topology algorithm over an authoritative {@link CompartmentGrid}.
 *
 * <p>The grid is mutated on the game thread first; the engine observes each applied write with
 * its previous state and then converges derived compartments under a visit budget. Work in
 * progress is staged: {@link #view()} always answers the last committed topology, so a tick that
 * runs out of budget can never publish half a split. A worker may run an engine against a grid
 * built from a snapshot, never against the live instance.
 */
public interface CompartmentEngine {

    /** Stable algorithm name for evidence and logs. */
    String name();

    /** Bind to a live or snapshot-built grid and schedule a full rebuild of derived state. */
    void attach(CompartmentGrid grid);

    /**
     * Bind like {@link #attach(CompartmentGrid)}, seeding identity continuity from a previously
     * published view: the rebuild votes each derived compartment toward the id its cells carried
     * there, and fresh ids mint at or above the watermark. This is how an asynchronous worker
     * continues the live engine's id lineage instead of reminting from one.
     *
     * @param grid the snapshot-built grid
     * @param continuity the last published view of the same ship
     * @param mintWatermark the live engine's next fresh id
     */
    default void attach(
            CompartmentGrid grid,
            dev.voidcraft.model.atmosphere.CompartmentPublishedView continuity,
            long mintWatermark) {
        attach(grid);
    }

    /** The next fresh id this engine would mint; the continuity watermark for workers. */
    default long mintWatermark() {
        return 1L;
    }

    /**
     * Observe one write that has already been applied to the bound grid.
     *
     * @param cell the written cell
     * @param before the state the grid held before the write
     * @param after the state the grid holds now
     */
    void onWrite(BlockCell cell, CellState before, CellState after);

    /**
     * Consume at most {@code visitBudget} visits of pending work. A visit is one cell examined
     * or one region-graph hop, so counts compare across algorithms.
     *
     * @param visitBudget maximum visits to consume
     * @return visits actually consumed
     */
    int pump(int visitBudget);

    /** Whether derived topology is still catching up to the grid. */
    boolean hasPendingWork();

    /** The last committed topology. */
    CompartmentPublishedView view();

    /** Partition fingerprint of the last committed topology, independent of ids. */
    CompartmentChecksum checksum();

    /** Visits consumed since the last {@link #resetVisitCount()}. */
    int visitCount();

    void resetVisitCount();

    void markOwnershipInvalid();

    void markOwnershipValid();

    boolean ownershipValid();

    /**
     * Pump until pending work is gone or the guard trips.
     *
     * @param visitBudget visits per pump
     */
    default void drain(int visitBudget) {
        int guard = 0;
        while (hasPendingWork()) {
            int used = pump(visitBudget);
            if (!hasPendingWork()) {
                return;
            }
            if (used == 0) {
                throw new IllegalStateException(
                        name() + " made no progress with budget " + visitBudget);
            }
            if (++guard > 1_000_000) {
                throw new IllegalStateException(name() + " did not converge");
            }
        }
    }
}
