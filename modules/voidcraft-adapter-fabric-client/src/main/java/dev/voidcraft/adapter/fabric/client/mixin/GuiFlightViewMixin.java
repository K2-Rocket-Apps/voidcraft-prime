package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task #34 (ADR-0099): no crosshair over the Helm's flight view. The game draws it for a first-person camera type,
 * which the player keeps while the chase camera stands behind the ship; there it marks nothing.
 */
@Mixin(Gui.class)
public abstract class GuiFlightViewMixin {

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noCrosshairOverTheFlightView(GuiGraphics graphics, CallbackInfo callback) {
        if (HelmFlightView.chasing()) {
            callback.cancel();
        }
    }
}
