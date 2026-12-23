package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0148 D11: a camouflaged or cloaked ship's block entities (consoles, viewscreens, chests) are not drawn for a
 * player outside her. Every renderer draws block entities through this dispatcher, Iris's shadow pass included, so it
 * is the second guard behind the ship engine's own renderer paths ({@link ClientShipEngine#hideShips}).
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderDispatcherHideMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private <E extends BlockEntity> void voidcraft$hideStealthedShip(E blockEntity, float partialTick,
            PoseStack poseStack, MultiBufferSource buffers, CallbackInfo callback) {
        if (blockEntity != null && ClientShips.engine().hidesBlock(blockEntity.getLevel(), blockEntity.getBlockPos())) {
            callback.cancel();
        }
    }
}
