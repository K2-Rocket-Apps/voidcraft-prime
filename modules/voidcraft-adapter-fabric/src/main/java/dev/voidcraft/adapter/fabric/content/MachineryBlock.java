package dev.voidcraft.adapter.fabric.content;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** A physical full-cell block with a server-written appearance and no new gameplay behavior. */
public class MachineryBlock extends Block {

    public MachineryBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(
                MachineryConditionProperty.CONDITION, MachineryConditionProperty.Value.OFFLINE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MachineryConditionProperty.CONDITION);
    }
}
