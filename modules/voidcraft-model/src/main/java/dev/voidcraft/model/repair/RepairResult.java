package dev.voidcraft.model.repair;

import java.util.Objects;
import java.util.Optional;

/** The immutable, replay-safe result of one repair action. */
public record RepairResult(
        RepairActionKey key,
        RepairTaskId task,
        RepairStatus status,
        Optional<RepairFaultCode> fault) {

    public RepairResult {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(fault, "fault");
        if (status == RepairStatus.REFUSED || status == RepairStatus.INTERRUPTED) {
            if (fault.isEmpty()) {
                throw new IllegalArgumentException(status + " repair result requires a fault");
            }
        } else if (fault.isPresent()) {
            throw new IllegalArgumentException(status + " repair result may not carry a fault");
        }
    }

    public static RepairResult started(RepairActionKey key, RepairTaskId task) {
        return new RepairResult(key, task, RepairStatus.STARTED, Optional.empty());
    }

    public static RepairResult ready(RepairActionKey key, RepairTaskId task) {
        return new RepairResult(key, task, RepairStatus.READY_TO_COMMIT, Optional.empty());
    }

    public static RepairResult completed(RepairActionKey key, RepairTaskId task) {
        return new RepairResult(key, task, RepairStatus.COMPLETED, Optional.empty());
    }

    public static RepairResult refused(RepairActionKey key, RepairTaskId task, RepairFaultCode fault) {
        return new RepairResult(key, task, RepairStatus.REFUSED, Optional.of(fault));
    }

    public static RepairResult interrupted(RepairActionKey key, RepairTaskId task, RepairFaultCode fault) {
        return new RepairResult(key, task, RepairStatus.INTERRUPTED, Optional.of(fault));
    }
}
