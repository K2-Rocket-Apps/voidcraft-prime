package dev.voidcraft.model.repair;

import dev.voidcraft.model.actor.ActorKey;
import java.util.Objects;

/** One actor-scoped, strictly increasing repair action identity. */
public record RepairActionKey(ActorKey actor, long sequence) {

    public RepairActionKey {
        Objects.requireNonNull(actor, "actor");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("repair action sequence must be positive");
        }
    }
}
