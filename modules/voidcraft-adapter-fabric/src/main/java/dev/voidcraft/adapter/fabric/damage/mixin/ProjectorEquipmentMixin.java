package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.personal.ProjectorItem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Avoid a tracking broadcast for each private battery tick on an otherwise unchanged projector. */
@Mixin(LivingEntity.class)
abstract class ProjectorEquipmentMixin {
    @Inject(method = "equipmentHasChanged", at = @At("HEAD"), cancellable = true)
    private void voidcraft$projectorMeters(ItemStack before, ItemStack after, CallbackInfoReturnable<Boolean> ci) {
        if (ProjectorItem.sameEquipment(before, after)) ci.setReturnValue(false);
    }
}
