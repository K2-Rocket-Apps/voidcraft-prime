package dev.voidcraft.adapter.fabric.tractor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The tractor emitter's block entity (tractor v2, picture plan P1), <b>for drawing only</b>: it exists so the client
 * has a block entity renderer to draw the Graviton emitter's moving parts from. It keeps no data and is saved as
 * nothing but its id and position: the block stays provenance and the component stays authority, exactly as before.
 *
 * <p>What the renderer draws comes from the emitter's state on the wire ({@code TractorEmitterClientState}), looked up
 * by the ship and the block's ship-local cell; nothing here is read by the server's simulation.
 */
public final class TractorEmitterBlockEntity extends BlockEntity {

    /**
     * @param pos where the emitter stands (a shipyard position on a ship)
     * @param state the emitter's block state
     */
    public TractorEmitterBlockEntity(BlockPos pos, BlockState state) {
        super(TractorRegistrations.EMITTER_BLOCK_ENTITY, pos, state);
    }

    /** @return which way the beam leaves: the drawn emitter's "up" */
    public Direction facing() {
        BlockState state = getBlockState();
        return state.hasProperty(TractorEmitterBlock.FACING)
                ? state.getValue(TractorEmitterBlock.FACING)
                : Direction.NORTH;
    }
}
