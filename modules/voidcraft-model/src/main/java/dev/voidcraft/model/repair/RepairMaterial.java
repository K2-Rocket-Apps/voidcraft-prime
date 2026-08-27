package dev.voidcraft.model.repair;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

/** One server-declared material cost held in escrow while repair work is underway. */
public record RepairMaterial(BlockTypeId type, int count) {

    public RepairMaterial {
        Objects.requireNonNull(type, "type");
        if (count <= 0) {
            throw new IllegalArgumentException("repair material count must be positive");
        }
    }
}
