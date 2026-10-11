package dev.voidcraft.adapter.fabric.content;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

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

    /** A sculpted silhouette cannot hide the entire face of the block behind it. */
    @Override
    public VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    /** Keep the existing opaque full-cell lighting contract independently of visual culling. */
    @Override
    public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return level.getMaxLightLevel();
    }
}
