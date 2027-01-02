package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.personal.AegisServer;
import dev.voidcraft.model.damage.PersonnelCombatTuning;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThrownTrident.class)
abstract class TridentShieldMixin {
    @Shadow private ItemStack tridentItem;
    @Shadow private boolean dealtDamage;
    @Unique private int voidcraft$tridentPaid;

    @Inject(method = "tick", at = @At("HEAD"))
    private void voidcraft$sweep(CallbackInfo ci) {
        var trident = (ThrownTrident) (Object) this;
        if (trident.level().isClientSide || dealtDamage) return;
        voidcraft$tridentPaid = AegisServer.interceptTrident(trident, tridentItem, voidcraft$tridentPaid, point -> {
            // Mirror vanilla's post-impact slowdown and let the normal loyalty and pickup logic run.
            dealtDamage = true;
            trident.setPos(point);
            trident.setDeltaMovement(trident.getDeltaMovement().multiply(-.01, -.1, -.01));
        });
    }

    @ModifyArg(method = "onHitEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"),
            index = 1)
    private float voidcraft$residual(float damage) {
        return Math.max(0, damage - PersonnelCombatTuning.healthFor(voidcraft$tridentPaid));
    }

    @Inject(method = "addAdditionalSaveData", at = @At("RETURN"))
    private void voidcraft$save(CompoundTag tag, CallbackInfo ci) {
        if (voidcraft$tridentPaid > 0) tag.putInt("voidcraft:trident_paid", voidcraft$tridentPaid);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("RETURN"))
    private void voidcraft$read(CompoundTag tag, CallbackInfo ci) {
        voidcraft$tridentPaid = Math.max(0, tag.getInt("voidcraft:trident_paid"));
    }
}
