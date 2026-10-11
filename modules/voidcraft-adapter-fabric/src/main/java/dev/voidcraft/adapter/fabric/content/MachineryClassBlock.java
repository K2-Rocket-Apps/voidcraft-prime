package dev.voidcraft.adapter.fabric.content;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** Class tooltip and the same presentation contract; other ComponentClassBlocks stay unchanged. */
public class MachineryClassBlock extends ComponentClassBlock {

    public MachineryClassBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(defaultBlockState().setValue(
                MachineryConditionProperty.CONDITION, MachineryConditionProperty.Value.OFFLINE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MachineryConditionProperty.CONDITION);
    }
}
