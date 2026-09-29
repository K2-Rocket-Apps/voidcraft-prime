package dev.voidcraft.adapter.fabric.hangar;

import dev.voidcraft.application.hangar.HangarControl;
import dev.voidcraft.model.hangar.HangarPanel;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * A hangar console (ADR-0076): use it and it shows the bay beside it, with the actions that bay
 * offers.
 *
 * <p>The block decides nothing. Using it asks the server's hangar control for the panel of the bay
 * the console serves; the control re-checks the developer flag, the player's permission, that this
 * is an in-service console of an active ship, that the player stands at it and that a bay is
 * registered beside it, and a refusal is shown above the hotbar and opens nothing.
 */
public final class HangarConsoleBlock extends Block {

    /** Which way the console's screen faces, toward whoever uses it. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /**
     * @param properties physical block properties
     */
    public HangarConsoleBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer operator)
                || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        Optional<HangarControl> control = HangarRegistrations.control();
        if (control.isEmpty()) {
            operator.displayClientMessage(Component.translatable("voidcraft.hangar.offline"), true);
            return InteractionResult.CONSUME;
        }
        HangarControl.Result<HangarPanel> panel = control.orElseThrow().panel(operator.getUUID(),
                HangarRegistrations.dimensionOf(server), new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
        if (panel.fault().isPresent()) {
            operator.displayClientMessage(HangarMenu.refusal(panel.fault().orElseThrow(), panel.detail()), true);
            return InteractionResult.CONSUME;
        }
        operator.openMenu(HangarMenu.factory(pos.immutable(), panel.value().orElseThrow()));
        return InteractionResult.CONSUME;
    }
}
