package dev.voidcraft.adapter.fabric.transit;

import dev.voidcraft.application.transit.TurboliftCar;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transit.TurboliftFault;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * A turbolift pad (Issue #281, ADR-0075): stand on it, use it, and pick a deck.
 *
 * <p>The block decides nothing. Using it asks the server's turbolift gateway what car this pad is,
 * and opens the car's panel with the stops the gateway listed; a pad of the ordinary world, or of a
 * ship that is not active, says so and opens nothing. A pad placed from a renamed item keeps that
 * name, which is what its stop is called on every other car of the ship.
 */
public final class TurboliftPadBlock extends BaseEntityBlock {

    /**
     * @param properties physical block properties
     */
    public TurboliftPadBlock(Properties properties) {
        super(properties);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TurboliftPadBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer,
            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && stack.hasCustomHoverName()
                && level.getBlockEntity(pos) instanceof TurboliftPadBlockEntity pad) {
            pad.setLabel(stack.getHoverName().getString());
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer rider)
                || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        Optional<TurboliftCar> car = TurboliftRegistrations.gateway().flatMap(gateway -> gateway.carAt(
                TurboliftRegistrations.dimensionOf(server), new BlockCell(pos.getX(), pos.getY(), pos.getZ())));
        if (car.isEmpty()) {
            rider.displayClientMessage(Component.translatable("voidcraft.turbolift.not_aboard"), true);
            return InteractionResult.CONSUME;
        }
        if (car.orElseThrow().stops().size() < 2) {
            rider.displayClientMessage(Component.translatable("voidcraft.turbolift.only_stop"), true);
            return InteractionResult.CONSUME;
        }
        // Stand on it, use it: a car opened from beside the pad, behind a wall or on the hull over it
        // would list the ship's decks to someone who is not in it (ADR-0075).
        boolean standing = TurboliftRegistrations.gateway().map(gateway -> gateway.standingOn(
                TurboliftRegistrations.riderOf(rider), TurboliftRegistrations.dimensionOf(server),
                new BlockCell(pos.getX(), pos.getY(), pos.getZ()))).orElse(false);
        if (!standing) {
            rider.displayClientMessage(Component.translatable(TurboliftFault.OUT_OF_REACH.translationKey()), true);
            return InteractionResult.CONSUME;
        }
        rider.openMenu(TurboliftMenu.factory(pos.immutable(), car.orElseThrow()));
        return InteractionResult.CONSUME;
    }
}
