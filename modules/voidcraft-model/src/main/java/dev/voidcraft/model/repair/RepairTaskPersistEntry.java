package dev.voidcraft.model.repair;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

/** Durable server-issued repair work order data, excluding its transient ship incarnation. */
public record RepairTaskPersistEntry(
        RepairTaskId id,
        RepairKind kind,
        RepairTarget target,
        RepairRecipe recipe,
        BlockTypeId replacement,
        String causeRef) {

    public RepairTaskPersistEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(recipe, "recipe");
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(causeRef, "causeRef");
        if (recipe.kind() != kind) {
            throw new IllegalArgumentException("repair task snapshot kind must match its recipe");
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("repair cause reference must contain 1..256 characters");
        }
    }
}
