package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.personal.AegisServer;
import net.minecraft.world.entity.projectile.AbstractArrow;
import dev.voidcraft.model.damage.PersonnelCombatTuning;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractArrow.class)
abstract class ArrowShieldMixin {
    @Unique private int voidcraft$absorbedEu;

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void voidcraft$intercept(CallbackInfo ci) {
        AbstractArrow arrow = (AbstractArrow) (Object) this;
        if (!arrow.level().isClientSide && !arrow.isRemoved()) {
            voidcraft$absorbedEu = AegisServer.intercept(arrow, voidcraft$absorbedEu);
            if (arrow.isRemoved()) ci.cancel();
        }
    }

    // Subtract after vanilla rounds its velocity term and calculates the critical bonus. Changing
    // the base damage instead rounds a fractional remainder up for a second time.
    @ModifyArg(method = "onHitEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"),
            index = 1)
    private float voidcraft$residual(float damage) {
        return Math.max(0, damage - PersonnelCombatTuning.healthFor(voidcraft$absorbedEu));
    }

    @Inject(method = "addAdditionalSaveData", at = @At("RETURN"))
    private void voidcraft$save(CompoundTag tag, CallbackInfo ci) {
        if (voidcraft$absorbedEu > 0) tag.putInt("voidcraft:absorbed_eu", voidcraft$absorbedEu);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("RETURN"))
    private void voidcraft$load(CompoundTag tag, CallbackInfo ci) {
        voidcraft$absorbedEu = Math.max(0, tag.getInt("voidcraft:absorbed_eu"));
    }
}
