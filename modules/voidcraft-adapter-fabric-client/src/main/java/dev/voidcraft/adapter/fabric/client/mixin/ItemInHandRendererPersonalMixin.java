package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponAnimation;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0149: a held phaser is drawn in first person where {@code PhaserHold} places it (equip, aim, recoil, sway,
 * sprint, vent, cell swap) with the holder's arms on its grips, instead of vanilla's static held-item pose. The off
 * hand is not drawn while it is on the weapon.
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererPersonalMixin {

    @Shadow
    @Final
    private EntityRenderDispatcher entityRenderDispatcher;

    // Own the two hands before vanilla applies camera-lag rotations and the changing equip stack.
    @Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void voidcraft$axHands(float partial, PoseStack poses, MultiBufferSource.BufferSource buffers,
            net.minecraft.client.player.LocalPlayer player, int light, CallbackInfo callback) {
        PersonalWeaponAnimation.beforeHands(poses);
        if (PersonalWeaponAnimation.axInHand() && PersonalWeaponAnimation.drawFirstPerson(entityRenderDispatcher,
                player, partial, InteractionHand.MAIN_HAND, player.getMainHandItem(), poses, buffers, light)) {
            buffers.endBatch();
            callback.cancel();
        }
    }

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void voidcraft$drawPhaser(AbstractClientPlayer player, float partialTick, float pitch,
            InteractionHand hand, float swingProgress, ItemStack stack, float equipProgress, PoseStack poses,
            MultiBufferSource buffers, int light, CallbackInfo callback) {
        if (PersonalWeaponAnimation.drawFirstPerson(entityRenderDispatcher, player, partialTick, hand, stack, poses,
                buffers, light)) {
            callback.cancel();
        }
    }
}
