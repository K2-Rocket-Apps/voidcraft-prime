package dev.voidcraft.model.crew;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * How much a crew task matters (ADR-0112 D4).
 *
 * <p>Two separate scales rather than one number, because they answer different questions: urgency is how
 * soon the work is needed (a breach venting now), consequence is how much is lost if it is never done (the
 * reactor's only coolant line). A scheduler weighs both, so a task's priority can be explained as "urgent
 * but minor" instead of as an opaque score.
 *
 * @param urgency how soon the work is needed, 0 to 1000
 * @param consequence how much is lost if it is never done, 0 to 1000
 * @param deadlineTick the simulation tick after which the task is pointless and is cancelled, if any
 */
public record CrewPriority(int urgency, int consequence, OptionalLong deadlineTick) {

    /** The top of both scales. */
    public static final int MAX = 1_000;

    public CrewPriority {
        Objects.requireNonNull(deadlineTick, "deadlineTick");
        if (urgency < 0 || urgency > MAX) {
            throw new IllegalArgumentException("urgency must be 0.." + MAX + ", got " + urgency);
        }
        if (consequence < 0 || consequence > MAX) {
            throw new IllegalArgumentException("consequence must be 0.." + MAX + ", got " + consequence);
        }
        if (deadlineTick.isPresent() && deadlineTick.getAsLong() < 0L) {
            throw new IllegalArgumentException("deadline must not be negative");
        }
    }

    /**
     * A priority with no deadline.
     *
     * @param urgency 0 to 1000
     * @param consequence 0 to 1000
     * @return the priority
     */
    public static CrewPriority of(int urgency, int consequence) {
        return new CrewPriority(urgency, consequence, OptionalLong.empty());
    }

    /**
     * This priority, due by a tick.
     *
     * @param tick the deadline
     * @return the priority with that deadline
     */
    public CrewPriority dueBy(long tick) {
        return new CrewPriority(urgency, consequence, OptionalLong.of(tick));
    }
}
