package dev.voidcraft.domain.hazard;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Set;

/** Server-owned initial fuel policy; callers may replace this catalog without changing spread code. */
public final class HazardFuelCatalog {
    private HazardFuelCatalog() {
    }

    public static Set<BlockTypeId> defaults() {
        return Set.of(
                new BlockTypeId("minecraft", "oak_planks"),
                new BlockTypeId("minecraft", "spruce_planks"),
                new BlockTypeId("minecraft", "birch_planks"),
                new BlockTypeId("minecraft", "jungle_planks"),
                new BlockTypeId("minecraft", "acacia_planks"),
                new BlockTypeId("minecraft", "dark_oak_planks"),
                new BlockTypeId("minecraft", "wool"));
    }
}
