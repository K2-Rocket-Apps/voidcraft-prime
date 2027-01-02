package dev.voidcraft.adapter.fabric.propulsion;

import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A swivel engine (ADR-0197): an engine block whose nozzle turns to where the push is needed. {@link #FACING} is the
 * middle of the half-ball its nozzle can reach. The block model is the fixed mount; the nozzle is drawn by a block
 * entity renderer so that it can turn, and the block entity holds and saves nothing.
 */
public final class SwivelEngineBlock extends ThrusterBlock implements EntityBlock {

    /**
     * @param properties block properties
     * @param componentClass the class tooltip
     */
    public SwivelEngineBlock(Properties properties, ComponentClassTooltip componentClass) {
        super(properties, componentClass);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SwivelEngineBlockEntity(pos, state);
    }
}
