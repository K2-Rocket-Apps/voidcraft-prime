package dev.voidcraft.adapter.fabric.warp;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * A Transwarp or Riptide core block (ADR-0185). What it does is the component discovery authors from it
 * ({@code WarpDriveCoreTypes}); the block carries only which way it faces, chosen at placement, and its
 * {@link WarpCorePhase}, which the server writes from committed warp state. Neither is gameplay state.
 */
public final class WarpDriveCoreBlock extends ComponentClassBlock {

    /** The way the core's face looks: toward the player who placed it. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    /** The core's look, projected from committed warp state (declared here so ship copies classify it, ADR-0144). */
    public static final EnumProperty<WarpCorePhase> PHASE = WarpCorePhase.PROPERTY;

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public WarpDriveCoreBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties.lightLevel(state -> state.getValue(WarpCorePhase.PROPERTY).light()), tooltip);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(PHASE, WarpCorePhase.DORMANT));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, PHASE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    @SuppressWarnings("deprecation")
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    @SuppressWarnings("deprecation")
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }
}
