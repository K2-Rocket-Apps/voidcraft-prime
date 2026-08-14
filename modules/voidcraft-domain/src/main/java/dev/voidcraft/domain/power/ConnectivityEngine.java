package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * One connectivity algorithm over an authoritative {@link PowerGraph}.
 *
 * <p>The graph is mutated on the game thread first. The engine then updates derived networks under
 * a visit budget. A worker may run an engine against a graph built from a snapshot, never against
 * the live instance.
 */
public interface ConnectivityEngine {

    /** Stable algorithm name for evidence and logs. */
    String name();

    /** Bind to a live or snapshot-built graph and rebuild derived state. */
    void attach(PowerGraph graph);

    /** Observe mutations that have already been applied to the bound graph. */
    void onMutations(List<PowerGraphMutation> mutations, LinkedHashSet<PowerNodeId> previewedNodes);

    /**
     * Observe mutations that have already been applied, with no extra preview seeds.
     *
     * @param mutations the batch
     */
    default void onMutations(List<PowerGraphMutation> mutations) {
        onMutations(mutations, new LinkedHashSet<>());
    }

    /**
     * Consume at most {@code visitBudget} node visits of pending rebuild work.
     *
     * @param visitBudget maximum nodes to dequeue
     * @return visits actually consumed
     */
    int pump(int visitBudget);

    /** Whether a rebuild is still in progress. */
    boolean hasPendingWork();

    /** Published view of the last committed assignment. */
    PowerPublishedView view();

    /** Partition fingerprint of the last committed assignment. */
    PowerChecksum checksum();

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
