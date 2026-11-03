package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponAnimation;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0149: a held phaser is drawn in first person by its own procedural animation (equip, aim, recoil, sway, sprint,
 * vent, cell swap) with the holder's arms on it, instead of vanilla's static held-item pose. The off hand is not
 * drawn while a rifle needs both.
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererPersonalMixin {

    @Shadow
    @Final
    private ItemRenderer itemRenderer;

    @Shadow
    @Final
    private EntityRenderDispatcher entityRenderDispatcher;

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void voidcraft$drawPhaser(AbstractClientPlayer player, float partialTick, float pitch,
            InteractionHand hand, float swingProgress, ItemStack stack, float equipProgress, PoseStack poses,
            MultiBufferSource buffers, int light, CallbackInfo callback) {
        if (PersonalWeaponAnimation.drawFirstPerson(itemRenderer, entityRenderDispatcher, player, partialTick, hand,
                stack, poses, buffers, light)) {
            callback.cancel();
        }
    }
}
