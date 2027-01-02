package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0130 D6: a seated pilot's number keys and triggers are the seat's, not the hotbar's or the hand's. The seat
 * reads and consumes them before vanilla does, and vanilla's swing, mining and item use stand down while a
 * Voidcraft seat is ridden. Nothing changes for a player who is not seated.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftSeatMixin {

    @Inject(method = "setScreen", at = @At("HEAD"))
    private void voidcraft$resetSteeringAtGuiBoundary(net.minecraft.client.gui.screens.Screen screen,
            CallbackInfo callback) {
        FighterFlightInput.screenChanged();
    }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void voidcraft$beginMouseFrame(boolean renderLevel, CallbackInfo callback) {
        FighterFlightInput.beginFrame();
    }

    /** After the frame's ticks and its mouse and pad were read, and before anything of it is drawn (ADR-0196). */
    @Inject(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/MouseHandler;turnPlayer()V", shift = At.Shift.AFTER))
    private void voidcraft$flyTheFighter(boolean renderLevel, CallbackInfo callback) {
        FighterPilot.frame();
    }

    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void voidcraft$seatKeysFirst(CallbackInfo callback) {
        FighterPilot.takeKeys((Minecraft) (Object) this);
        SeatInput.beforeKeybinds((Minecraft) (Object) this);
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noSwingFromTheChair(CallbackInfoReturnable<Boolean> callback) {
        if (SeatClientState.seated() || FighterPilot.active()) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noMiningFromTheChair(boolean leftClick, CallbackInfo callback) {
        if (SeatClientState.seated() || FighterPilot.active()) {
            callback.cancel();
        }
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noItemUseFromTheChair(CallbackInfo callback) {
        if (SeatClientState.seated() || FighterPilot.active()) {
            callback.cancel();
        }
    }
}
