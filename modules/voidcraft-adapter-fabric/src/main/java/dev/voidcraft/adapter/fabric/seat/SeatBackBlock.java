package dev.voidcraft.adapter.fabric.seat;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A chair's backrest (ADR-0125): the cell above a {@link CommandSeatBlock}. It carries nothing of its own — no
 * station, no block entity, no item — and goes when its seat goes. It wears its seat's alert level, so the crown and
 * status strips light with the rest of the chair, and using it sits the player down exactly as the seat does.
 */
public final class SeatBackBlock extends Block {

    /** The way the occupant looks; always its seat's. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /** @param properties the block's properties */
    public SeatBackBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any()
                .setValue(FACING, Direction.NORTH)
                .setValue(BridgeStationBlock.ALERT_LEVEL, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, BridgeStationBlock.ALERT_LEVEL);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbour, LevelAccessor level,
            BlockPos pos, BlockPos neighbourPos) {
        if (direction != Direction.DOWN) {
            return super.updateShape(state, direction, neighbour, level, pos, neighbourPos);
        }
        if (!(neighbour.getBlock() instanceof CommandSeatBlock seat) || seat.back() != this) {
            return Blocks.AIR.defaultBlockState();
        }
        // The seat's alert level is the chair's; its block entity writes it there, and the backrest follows.
        return state.setValue(BridgeStationBlock.ALERT_LEVEL, neighbour.getValue(BridgeStationBlock.ALERT_LEVEL))
                .setValue(FACING, neighbour.getValue(CommandSeatBlock.FACING));
    }

    /** What the crosshair picks: the space over the seat pan too, so looking at the chair's back or pan sits. */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SeatShapes.backPick(state.getValue(FACING));
    }

    /** What bodies collide with: the backrest and headrest only. */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
            CollisionContext context) {
        return SeatShapes.back(state.getValue(FACING));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel server)
                || !(level.getBlockState(pos.below()).getBlock() instanceof CommandSeatBlock)) {
            return InteractionResult.PASS;
        }
        return SeatService.sit(serverPlayer, server, pos.below()) ? InteractionResult.CONSUME : InteractionResult.FAIL;
    }
}
