package dev.voidcraft.adapter.fabric.content;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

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

    /** The render shell is smaller than the physical full-cell component. */
    @Override
    public VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return level.getMaxLightLevel();
    }
}
