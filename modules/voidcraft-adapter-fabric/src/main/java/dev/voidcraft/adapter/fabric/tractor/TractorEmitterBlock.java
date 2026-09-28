package dev.voidcraft.adapter.fabric.tractor;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * A placed tractor emitter (ADR-0072, issue #274). Plain block, not a block entity: <b>the block is
 * provenance; the component is authority</b>, exactly as {@code WeaponMountBlock} says of itself.
 *
 * <p>{@link #FACING} is the beam axis, taken un-opposed as a weapon mount's is
 * ({@code TractorDiscoveryRules.beamAxisOf}): on placement it takes
 * {@code context.getNearestLookingDirection()} directly, so <b>the emitter points the way its placer
 * was looking</b> — stand inside a hull, look out through a gap in the plating, and the beam goes out
 * through it. Turning it with the orientation dialog is a new block state, which discovery notices
 * and re-authors the axis from.
 */
public final class TractorEmitterBlock extends Block {

    /** Which way the beam leaves. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /**
     * @param properties the block's behaviour
     */
    public TractorEmitterBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any().setValue(FACING, Direction.NORTH));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getNearestLookingDirection());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }
}
