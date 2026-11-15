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
 * id and facing; {@link TransporterCondition#PROPERTY} is written by the server from its installation's state, and a
 * core's or buffer's {@link TransporterMotion} and a core's charge too, which its block entity's renderer animates.
 */
public final class TransporterMachineBlock extends ComponentClassBlock
        implements net.minecraft.world.level.block.EntityBlock {

    /** Its look, written by the server ({@link TransporterCondition}). */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<TransporterCondition> CONDITION =
            TransporterCondition.PROPERTY;

    /** How it moves, written by the server ({@link TransporterMotion}): a core's and a buffer's change. */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<TransporterMotion> MOTION =
            TransporterMotion.PROPERTY;

    /** A core's capacitor in quarters, written by the server; 0 on every other machine. */
    public static final net.minecraft.world.level.block.state.properties.IntegerProperty CHARGE =
            TransporterMotion.CHARGE;

    /** The cabinet's front. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public TransporterMachineBlock(Properties properties, ComponentClassTooltip tooltip) {
        this(properties, tooltip, false);
    }

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     * @param animated whether it has a block entity to animate it: a core and a buffer do, an inhibitor does not
     */
    public TransporterMachineBlock(Properties properties, ComponentClassTooltip tooltip, boolean animated) {
        super(properties, tooltip);
        this.animated = animated;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(TransporterCondition.PROPERTY, TransporterCondition.OFFLINE)
                .setValue(MOTION, TransporterMotion.IDLE).setValue(CHARGE, 0));
    }

    private final boolean animated;

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, TransporterCondition.PROPERTY, MOTION, CHARGE);
    }

    @Override
    public net.minecraft.world.level.block.entity.BlockEntity newBlockEntity(net.minecraft.core.BlockPos pos,
            BlockState state) {
        return animated ? new TransporterEquipmentBlockEntity(pos, state) : null;
    }

    @Override
    public <T extends net.minecraft.world.level.block.entity.BlockEntity>
            net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(net.minecraft.world.level.Level level,
                    BlockState state, net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        return TransporterEquipmentBlockEntity.tickerFor(level, type);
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
