package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponAnimation;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0149 Amendment 2: a humanoid's main-hand phaser is drawn where its hands hold it ({@code PhaserHold}), barrel
 * along the look, rather than hung off one hand by the item model's display transform, which pointed it backwards.
 * Every client sees every holder this way. A model that is not humanoid keeps vanilla's drawing.
 */
@Mixin(ItemInHandLayer.class)
public abstract class ItemInHandLayerPersonalMixin {

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void voidcraft$drawHeldPhaser(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
            HumanoidArm arm, PoseStack poses, MultiBufferSource buffers, int light, CallbackInfo callback) {
        if (PersonalWeaponAnimation.drawThirdPerson(
                ((RenderLayer<?, ?>) (Object) this).getParentModel(), entity, stack, arm, poses, buffers, light)) {
            callback.cancel();
        }
    }
}
