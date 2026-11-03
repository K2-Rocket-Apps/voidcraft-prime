package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0149: while a phaser is in the main hand the attack key is its trigger. Vanilla neither swings, attacks the
 * entity under the crosshair, nor mines the block there; the press is sent to the server as intent, and the server
 * decides whether anything fires.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftPersonalTriggerMixin {

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void voidcraft$phaserTrigger(CallbackInfoReturnable<Boolean> callback) {
        Minecraft client = (Minecraft) (Object) this;
        if (PersonalWeaponClient.holdsPhaser(client)) {
            PersonalWeaponClient.onAttackPressed(client);
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void voidcraft$phaserDoesNotMine(boolean leftClick, CallbackInfo callback) {
        if (PersonalWeaponClient.holdsPhaser((Minecraft) (Object) this)) {
            callback.cancel();
        }
    }
}
