package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * The phaser armory rack (ADR-0149): a ship fitting that stores six phasers or cells and charges them from the ship's
 * power. Right-click with a phaser or a cell in hand to dock it in the first free slot; sneak and right-click with an
 * empty hand to take the fullest weapon back; right-click otherwise to open it.
 */
public final class ArmoryRackBlock extends BaseEntityBlock {

    /** Which way the rack's face looks. */
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

    public ArmoryRackBlock(Properties properties) {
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
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ArmoryRackBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return createTickerHelper(type, PersonalCombatRegistrations.rackBlockEntityType(),
                (tickLevel, pos, tickState, rack) -> {
                    if ((tickLevel.getGameTime() + pos.asLong()) % 20 == 0) {
                        rack.expire(tickLevel.getServer() == null ? tickLevel.getGameTime()
                                : tickLevel.getServer().overworld().getGameTime());
                    }
                });
    }

    @Override
    @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof ArmoryRackBlockEntity rack)) {
            return InteractionResult.PASS;
        }
        ItemStack held = player.getItemInHand(hand);
        if (ArmoryRackBlockEntity.accepts(held)) {
            for (int slot = 0; slot < ArmoryRackBlockEntity.SLOTS; slot++) {
                if (rack.getItem(slot).isEmpty()) {
                    rack.setItem(slot, held.split(1));
                    level.playSound(null, pos, SoundEvents.ARMOR_EQUIP_IRON, SoundSource.BLOCKS, 0.6f, 1.3f);
                    return InteractionResult.CONSUME;
                }
            }
        } else if (held.isEmpty() && player.isShiftKeyDown()) {
            int best = -1;
            int bestWidth = -1;
            for (int slot = 0; slot < ArmoryRackBlockEntity.SLOTS; slot++) {
                ItemStack candidate = rack.getItem(slot);
                if (candidate.getItem() instanceof PhaserItem && candidate.getBarWidth() > bestWidth) {
                    best = slot;
                    bestWidth = candidate.getBarWidth();
                }
            }
            if (best >= 0) {
                player.setItemInHand(hand, rack.removeItem(best, 1));
                level.playSound(null, pos, SoundEvents.ARMOR_EQUIP_IRON, SoundSource.BLOCKS, 0.6f, 1.1f);
                return InteractionResult.CONSUME;
            }
        }
        player.openMenu(rack);
        return InteractionResult.CONSUME;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moved) {
        if (!state.is(replacement.getBlock()) && level.getBlockEntity(pos) instanceof ArmoryRackBlockEntity rack) {
            Containers.dropContents(level, pos, rack);
        }
        super.onRemove(state, level, pos, replacement, moved);
    }
}
