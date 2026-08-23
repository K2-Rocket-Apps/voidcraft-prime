package dev.voidcraft.domain.atmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Runs jobs on the calling thread. Deterministic tests use this; it still only sees snapshots.
 */
public final class InlineCompartmentJobExecutor implements CompartmentJobExecutor {

    private final List<CompartmentTopologyJob> completed = new ArrayList<>();

    @Override
    public boolean submit(CompartmentTopologyJob job) {
        Objects.requireNonNull(job, "job");
        job.run();
        completed.add(job);
        return true;
    }

    @Override
    public List<CompartmentTopologyJob> drainCompleted() {
        List<CompartmentTopologyJob> drained = List.copyOf(completed);
        completed.clear();
        return drained;
    }
}
