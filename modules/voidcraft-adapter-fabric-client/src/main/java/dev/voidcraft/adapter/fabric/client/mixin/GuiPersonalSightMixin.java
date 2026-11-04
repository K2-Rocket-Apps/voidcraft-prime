package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.personal.PersonalSightHud;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ADR-0149 Amendment 2: through the rifle's scope, its reticle is the crosshair. */
@Mixin(Gui.class)
public abstract class GuiPersonalSightMixin {

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void voidcraft$theScopeIsTheCrosshair(GuiGraphics graphics, CallbackInfo callback) {
        if (PersonalSightHud.ownsCrosshair()) {
            callback.cancel();
        }
    }
}
