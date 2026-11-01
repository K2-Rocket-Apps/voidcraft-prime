package dev.voidcraft.adapter.fabric.appearance;

import java.util.Objects;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * One restyled cell: which block it was restyled on, and what to draw instead.
 *
 * <p>The original block is what keeps a record honest. A record applies only while the cell still holds that
 * block; if the block is replaced by a different one, the record no longer describes it, so it is never drawn
 * there. A block destroyed by damage leaves its record behind, so the repaired block looks as it did.
 *
 * @param original the block the appearance was chosen for
 * @param appearance the block state to draw, before the original's matching properties are copied onto it
 */
public record AppearanceEntry(Block original, BlockState appearance) {

    public AppearanceEntry {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(appearance, "appearance");
    }

    /**
     * @param real the block a cell holds now
     * @return whether this record describes it
     */
    public boolean appliesTo(BlockState real) {
        return real.getBlock() == original;
    }
}
