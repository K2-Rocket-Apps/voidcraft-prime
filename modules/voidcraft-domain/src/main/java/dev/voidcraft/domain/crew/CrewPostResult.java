package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewTaskId;
import java.util.Objects;
import java.util.Optional;

/**
 * What the board did with one report.
 *
 * @param status what happened
 * @param task the task it concerns, empty when the post was refused
 */
public record CrewPostResult(Status status, Optional<CrewTaskId> task) {

    /** What the board did. */
    public enum Status {
        /** A new task was posted. */
        POSTED,
        /** The existing task for that source key was changed. */
        UPDATED,
        /** The existing task for that source key already said this. */
        UNCHANGED,
        /** The ship's board is full; nothing was posted and nothing held was evicted. */
        REFUSED_FULL
    }

    public CrewPostResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(task, "task");
        if ((status == Status.REFUSED_FULL) == task.isPresent()) {
            throw new IllegalArgumentException(status + " must" + (task.isPresent() ? " not" : "") + " name a task");
        }
    }
}
