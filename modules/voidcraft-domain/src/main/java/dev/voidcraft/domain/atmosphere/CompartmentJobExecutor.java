package dev.voidcraft.domain.atmosphere;

import java.util.List;

/**
 * Runs compartment-topology jobs. The game thread never shares a live grid with the
 * implementation.
 */
public interface CompartmentJobExecutor {

    /** Accept one job. A bounded executor may refuse. */
    boolean submit(CompartmentTopologyJob job);

    /** Completed jobs, in completion order, removing them from the executor. */
    List<CompartmentTopologyJob> drainCompleted();
}
