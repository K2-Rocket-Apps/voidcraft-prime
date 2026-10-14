package dev.voidcraft.adapter.fabric.hull;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.AbstractGlassBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A clear canopy pane: a full, sealing cell of glass that lets sight and light through, so a cockpit shows the space
 * outside it. Two panes side by side draw no face between them, so a canopy reads as one sheet, not a grid.
 */
public class CanopyGlassBlock extends AbstractGlassBlock {

    /** @param properties the block's properties */
    public CanopyGlassBlock(Properties properties) {
        super(properties);
    }

    @Override
    public boolean skipRendering(BlockState state, BlockState adjacent, Direction direction) {
        return adjacent.getBlock() instanceof CanopyGlassBlock || super.skipRendering(state, adjacent, direction);
    }
}
