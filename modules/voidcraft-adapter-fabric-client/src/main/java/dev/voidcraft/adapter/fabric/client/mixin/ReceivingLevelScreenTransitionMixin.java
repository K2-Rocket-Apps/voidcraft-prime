package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.space.TransitionFrame;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ADR-0126 D8: the loading screen of a change into or out of space shows the last frame, dimmed, instead of dirt. */
@Mixin(ReceivingLevelScreen.class)
public abstract class ReceivingLevelScreenTransitionMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void voidcraft$showTheLastFrame(GuiGraphics graphics, int mouseX, int mouseY, float partialTick,
            CallbackInfo callback) {
        boolean drew = TransitionFrame.draw(graphics);
        TransitionFrame.screenDrawn(drew);
        if (drew) {
            callback.cancel();
        }
    }

    @Inject(method = "onClose", at = @At("TAIL"))
    private void voidcraft$forgetTheLastFrame(CallbackInfo callback) {
        TransitionFrame.screenClosed();
        TransitionFrame.release();
    }
}
