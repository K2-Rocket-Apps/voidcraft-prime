package dev.voidcraft.adapter.fabric.drone;

import java.util.Optional;
import java.util.function.BiFunction;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** The solid floor anchor beneath the cradle of an installed repair bay. */
public final class DroneBayControllerBlock extends Block implements EntityBlock {

    public static BlockEntityType<DroneBayControllerBlockEntity> type;

    DroneBayControllerBlock() {
        super(Properties.of().strength(4, 12).sound(SoundType.METAL));
    }

    static void register() {
        ResourceLocation id = RepairDroneIds.BAY_CONTROLLER;
        Block block = RepairDroneRegistrations.BAY_CONTROLLER_BLOCK;
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new net.minecraft.world.item.BlockItem(block,
                new net.minecraft.world.item.Item.Properties()));
        type = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id,
                FabricBlockEntityTypeBuilder.create(DroneBayControllerBlockEntity::new, block).build());
    }

    public static void onCommission(BiFunction<ServerPlayer, BlockPos, Optional<String>> commission) {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            BlockPos pos = hit.getBlockPos();
            if (hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty() || player.isSpectator()
                    || !player.getAbilities().mayBuild
                    || !level.getBlockState(pos).is(RepairDroneRegistrations.BAY_CONTROLLER_BLOCK)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer crew) {
                commission.apply(crew, pos)
                        .ifPresent(text -> crew.displayClientMessage(Component.literal(text), false));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        });
    }

    @Override
    public DroneBayControllerBlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DroneBayControllerBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }
}
