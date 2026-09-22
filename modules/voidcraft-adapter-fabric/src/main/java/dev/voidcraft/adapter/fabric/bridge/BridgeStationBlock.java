package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.adapter.fabric.repair.RepairInteractionBridge;
import dev.voidcraft.adapter.fabric.repair.RepairToolItem;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * A physical bridge station console: Helm, Engineering, and Tactical are three instances of this
 * one class, distinguished by the {@link StationRole} each is constructed with.
 *
 * <p>{@link #ALERT_LEVEL} is the block's one dynamic property. It is not gameplay state — nothing
 * reads it back as an input — it exists so the console's own light output is a direct, always-on,
 * no-networking-required projection of {@link dev.voidcraft.model.bridge.AlertLevel}: every nearby
 * player sees a calm blue console shift to pulsing red as the ship's condition really worsens,
 * through ordinary block-state replication rather than a bespoke packet.
 */
public final class BridgeStationBlock extends BaseEntityBlock {

    /** Ship-wide alert severity this console is currently lit for, 0 (nominal) to 3 (critical). */
    public static final IntegerProperty ALERT_LEVEL = IntegerProperty.create("alert_level", 0, 3);

    /** Which way the console's screen faces. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    private final StationRole role;
    private final ControlSharing sharing;

    /**
     * @param properties the block's placement properties
     * @param role what this console is for
     * @param sharing whether the station admits concurrent leases
     */
    public BridgeStationBlock(Properties properties, StationRole role, ControlSharing sharing) {
        super(properties);
        this.role = Objects.requireNonNull(role, "role");
        this.sharing = Objects.requireNonNull(sharing, "sharing");
        registerDefaultState(getStateDefinition().any()
                .setValue(ALERT_LEVEL, 0)
                .setValue(FACING, Direction.NORTH));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /**
     * The role this console instance is for.
     *
     * @return the role
     */
    public StationRole role() {
        return role;
    }

    /**
     * Whether this console admits concurrent leases.
     *
     * @return the sharing mode
     */
    public ControlSharing sharing() {
        return sharing;
    }

    @Override
    protected void createBlockStateDefinition(
            StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(ALERT_LEVEL, FACING);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BridgeStationBlockEntity(blockEntityTypeFor(role), pos, state, role, sharing);
    }

    /**
     * The block entity type registered for one console role.
     *
     * <p>Each role has its own type because a block entity is reconstructed from saved NBT with no
     * reference to the block that is present, so one shared type would reassign every console to
     * whichever role the factory hardcoded. See {@link BridgeRegistrations}.
     */
    private static BlockEntityType<BridgeStationBlockEntity> blockEntityTypeFor(StationRole role) {
        if (role.equals(StationRoles.ENGINEERING)) {
            return BridgeRegistrations.engineeringStationBlockEntityType();
        }
        if (role.equals(StationRoles.TACTICAL)) {
            return BridgeRegistrations.tacticalStationBlockEntityType();
        }
        return BridgeRegistrations.helmStationBlockEntityType();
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
    public void onRemove(
            BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof BridgeStationBlockEntity station) {
            station.onBlockBroken();
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public InteractionResult use(
            BlockState state,
            Level level,
            BlockPos pos,
            Player player,
            InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            java.util.Optional<dev.voidcraft.model.repair.RepairToolId> repairTool =
                    RepairToolItem.toolOf(player.getItemInHand(hand));
            if (repairTool.isPresent() && RepairInteractionBridge.submit(
                    serverPlayer, pos, hit.getDirection(), repairTool.orElseThrow())) {
                return InteractionResult.CONSUME;
            }
        }
        BlockEntity entity = level.getBlockEntity(pos);
        if (entity instanceof BridgeStationBlockEntity station) {
            return station.onUse(player) ? InteractionResult.CONSUME : InteractionResult.FAIL;
        }
        return InteractionResult.PASS;
    }
}
