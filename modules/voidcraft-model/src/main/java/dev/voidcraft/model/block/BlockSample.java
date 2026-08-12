package dev.voidcraft.model.block;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * What one ship-local cell contains, as of the tick it was sampled in.
 *
 * <p>Three fields on purpose. Everything a gameplay system wants to know beyond "what is here and
 * does it block" — hardness, component identity, capability, health, seal behaviour — belongs to
 * the issue that owns that model, and a Ship API that answered those questions would be deciding
 * them.
 *
 * @param cell the cell that was sampled
 * @param type what is in it
 * @param solid whether it blocks movement and seals a compartment boundary
 */
public record BlockSample(BlockCell cell, BlockTypeId type, boolean solid) {

    public BlockSample {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(type, "type");
    }

    /**
     * An empty cell.
     *
     * @param cell the cell
     * @return a sample reporting air and no occupancy
     */
    public static BlockSample empty(BlockCell cell) {
        return new BlockSample(cell, BlockTypeId.AIR, false);
    }
}
