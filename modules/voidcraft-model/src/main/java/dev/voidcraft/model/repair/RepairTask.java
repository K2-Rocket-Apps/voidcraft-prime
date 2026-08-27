package dev.voidcraft.model.repair;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/** A server-issued physical repair work order derived from committed damage or a crew report. */
public record RepairTask(
        RepairTaskId id,
        ShipHandle ship,
        RepairKind kind,
        RepairTarget target,
        RepairRecipe recipe,
        BlockTypeId replacement,
        String causeRef) {

    public RepairTask {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(recipe, "recipe");
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(causeRef, "causeRef");
        if (recipe.kind() != kind) {
            throw new IllegalArgumentException("repair task kind must match its recipe");
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("repair cause reference must contain 1..256 characters");
        }
    }
}
