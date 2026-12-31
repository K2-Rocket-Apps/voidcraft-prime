package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import java.util.List;
import java.util.Objects;

/**
 * What one server tick did. A tick is {@link RegionConfig#stepsPerTick()} steps, unless a crash has more work than its
 * share of the tick: then that crash takes fewer steps and runs in slow motion.
 *
 * @param steps the steps that were taken, in order
 * @param work  what each group used, in the order of their first bodies. A group that had to wait is there with 0 steps
 */
public record TickResult(List<StepResult> steps, List<GroupTick> work) {

    public TickResult {
        steps = List.copyOf(steps);
        work = List.copyOf(work);
    }

    /**
     * What one group used in one tick.
     *
     * @param group       the first body of the group
     * @param steps       how many steps it took
     * @param solverWork  contacts, and cells that came off or changed
     * @param worldBlocks world blocks its last finished step wants written
     * @param seconds     how much time went by for it; a step may be shorter than a sixtieth of a second
     */
    public record GroupTick(BodyId group, int steps, long solverWork, int worldBlocks, double seconds) {

        public GroupTick {
            Objects.requireNonNull(group, "group");
        }
    }
}
