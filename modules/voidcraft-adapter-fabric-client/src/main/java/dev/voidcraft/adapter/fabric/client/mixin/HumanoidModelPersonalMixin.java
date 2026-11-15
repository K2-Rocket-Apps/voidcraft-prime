package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponAnimation;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0149: a player holding a phaser holds it as a weapon in every client's view: a rifle in both hands, a pistol at
 * a low ready that comes up to the eye to aim, recoil on every shot this client was told of. Applied last, so the
 * player model's sleeves (which copy the arms afterwards) and any armour layer follow.
 */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelPersonalMixin<T extends LivingEntity> {

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void voidcraft$holdPhaser(T entity, float limbSwing, float limbSwingAmount, float ageInTicks,
            float netHeadYaw, float headPitch, CallbackInfo callback) {
        PersonalWeaponAnimation.poseArms((HumanoidModel<?>) (Object) this, entity, limbSwing, limbSwingAmount,
                ageInTicks);
    }
}
