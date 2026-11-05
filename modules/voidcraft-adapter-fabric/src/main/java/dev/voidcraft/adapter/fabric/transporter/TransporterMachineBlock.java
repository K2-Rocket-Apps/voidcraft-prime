package dev.voidcraft.adapter.fabric.transporter;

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

/**
 * A transporter core or pattern buffer (ADR-0152): a cabinet whose front faces whoever placed it. Discovery reads its
 * id and facing; {@link TransporterCondition#PROPERTY} is written by the server from its installation's state.
 */
public final class TransporterMachineBlock extends ComponentClassBlock {

    /** The cabinet's front. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public TransporterMachineBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(TransporterCondition.PROPERTY, TransporterCondition.OFFLINE));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, TransporterCondition.PROPERTY);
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
