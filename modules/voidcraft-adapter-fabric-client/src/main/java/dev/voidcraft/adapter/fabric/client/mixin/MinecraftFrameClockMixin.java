package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.warp.WarpFrame;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sets the time of a picture just before any of it is drawn. Not at the head of the renderer itself: Valkyrien Skies
 * places the ships there, and which of the two came first would be left to chance.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftFrameClockMixin {

    @Inject(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;render(FJZ)V"))
    private void voidcraft$beginThePicture(boolean renderLevel, CallbackInfo callback) {
        WarpFrame.begin();
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;render(FJZ)V", shift = At.Shift.AFTER))
    private void voidcraft$endThePicture(boolean renderLevel, CallbackInfo callback) {
        WarpFrame.end();
    }
}
