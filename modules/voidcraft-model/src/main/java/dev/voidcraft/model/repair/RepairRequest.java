package dev.voidcraft.model.repair;

import java.util.Objects;

/** A client or automation request to begin server-issued repair work. */
public record RepairRequest(RepairActionKey key, RepairTaskId task, RepairTarget target) {

    public RepairRequest {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(target, "target");
    }
}
