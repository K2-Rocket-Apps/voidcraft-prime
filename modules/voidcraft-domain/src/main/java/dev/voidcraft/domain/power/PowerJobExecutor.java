package dev.voidcraft.domain.power;

import java.util.List;

/**
 * Runs topology jobs. The game thread never shares a live graph with the implementation.
 */
public interface PowerJobExecutor {

    /** Accept one job. A bounded executor may refuse. */
    boolean submit(PowerTopologyJob job);

    /** Completed jobs, in completion order, removing them from the executor. */
    List<PowerTopologyJob> drainCompleted();
}
