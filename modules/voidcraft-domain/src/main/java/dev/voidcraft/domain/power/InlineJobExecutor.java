package dev.voidcraft.domain.power;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Runs jobs on the calling thread. Deterministic tests use this; it still only sees snapshots.
 */
public final class InlineJobExecutor implements PowerJobExecutor {

    private final List<PowerTopologyJob> completed = new ArrayList<>();

    @Override
    public boolean submit(PowerTopologyJob job) {
        Objects.requireNonNull(job, "job");
        job.run();
        completed.add(job);
        return true;
    }

    @Override
    public List<PowerTopologyJob> drainCompleted() {
        List<PowerTopologyJob> drained = List.copyOf(completed);
        completed.clear();
        return drained;
    }
}
