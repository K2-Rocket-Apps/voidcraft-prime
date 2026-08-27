package dev.voidcraft.model.repair;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

/** A server-owned repair recipe; requests refer to a task and cannot nominate its outcome. */
public record RepairRecipe(
        RepairKind kind,
        RepairToolId tool,
        RepairMaterial material,
        int requiredTicks,
        BlockTypeId replacement) {

    public RepairRecipe {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(tool, "tool");
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(replacement, "replacement");
        if (requiredTicks <= 0) {
            throw new IllegalArgumentException("repair work duration must be positive");
        }
    }
}
