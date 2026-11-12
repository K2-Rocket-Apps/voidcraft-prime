package dev.voidcraft.adapter.fabric.seat;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlock;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.model.helm.PilotControlStyle;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import org.jetbrains.annotations.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A physical chair a player sits in to hold a station (ADR-0129): the Conn of a single-seat ship, or a crewed
 * bridge's Captain's chair.
 *
 * <p>Two cells tall: this block is the seat, and carries the station, its block entity (an ordinary
 * {@link BridgeStationBlockEntity} of the chair's role) and the seat entity; the {@link SeatBackBlock} above it is
 * the backrest. They are two blocks rather than one block with two halves so a ship blueprint, which places a block
 * type and a facing, can build a chair. Using either sits the player down through the console's own seating path;
 * nothing about a chair grants anything a console of the same role would not.
 *
 * <p>{@link #FACING} is the way the occupant looks: placing a chair turns it to face whoever placed it.
 */
public final class CommandSeatBlock extends BaseEntityBlock {

    /** The way the occupant looks. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /** Persisted and replicated with the chair; unspecified old states select Method #2. */
    public static final IntegerProperty FLIGHT_STYLE = IntegerProperty.create("flight_style", 1, 12);

    /** Comparison chairs keep all assist changes local, including the Method #2 comparison chair. */
    public static final BooleanProperty FLIGHT_COMPARISON = BooleanProperty.create("flight_comparison");

    private final StationRole role;
    private final ControlSharing sharing;

    /**
     * @param properties the block's properties
     * @param role the station the chair holds
     * @param sharing whether the station admits concurrent leases
     */
    public CommandSeatBlock(Properties properties, StationRole role, ControlSharing sharing) {
        super(properties);
        this.role = Objects.requireNonNull(role, "role");
        this.sharing = Objects.requireNonNull(sharing, "sharing");
        registerDefaultState(getStateDefinition().any()
                .setValue(FACING, Direction.NORTH)
                .setValue(FLIGHT_STYLE, PilotControlStyle.DIRECT_MOUSELOOK.id())
                .setValue(FLIGHT_COMPARISON, false)
                .setValue(BridgeStationBlock.ALERT_LEVEL, 0));
    }

    /** @return the station the chair holds */
    public StationRole role() {
        return role;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, BridgeStationBlock.ALERT_LEVEL, FLIGHT_STYLE, FLIGHT_COMPARISON);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        Level level = context.getLevel();
        if (pos.getY() >= level.getMaxBuildHeight() - 1 || !level.getBlockState(pos.above()).canBeReplaced(context)) {
            return null;
        }
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /** @return the backrest block this chair stands under */
    public SeatBackBlock back() {
        return SeatRegistrations.backOf(this);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer,
            ItemStack stack) {
        level.setBlock(pos.above(), back().defaultBlockState().setValue(SeatBackBlock.FACING, state.getValue(FACING)),
                Block.UPDATE_ALL);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbour, LevelAccessor level,
            BlockPos pos, BlockPos neighbourPos) {
        if (direction == Direction.UP && !neighbour.is(back())) {
            // A seat whose backrest is gone is no chair: it goes too, as a door's half does.
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighbour, level, pos, neighbourPos);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    /** What the crosshair picks: most of the cell, so a right-click anywhere on the chair sits the player down. */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SeatShapes.seatPick(state.getValue(FACING));
    }

    /** What bodies collide with: the chair's own silhouette, so the step in front and the space round it are free. */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
            CollisionContext context) {
        return SeatShapes.seat(state.getValue(FACING));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BridgeStationBlockEntity(SeatRegistrations.blockEntityTypeFor(this), pos, state, role, sharing);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (levelIn, pos, stateIn, entity) -> ((BridgeStationBlockEntity) entity).serverTick(levelIn, pos);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock())) {
            // Whoever sits here stands up first, through the seat's own release path, before the station goes.
            if (level instanceof ServerLevel server) {
                SeatService.chairRemoved(server, pos);
            }
            if (level.getBlockEntity(pos) instanceof BridgeStationBlockEntity station) {
                station.onBlockBroken();
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel server)) {
            return InteractionResult.PASS;
        }
        return SeatService.sit(serverPlayer, server, pos) ? InteractionResult.CONSUME : InteractionResult.FAIL;
    }
}
