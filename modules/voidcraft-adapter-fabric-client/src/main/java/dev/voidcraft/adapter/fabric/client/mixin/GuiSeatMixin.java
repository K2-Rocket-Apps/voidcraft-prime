package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.seat.holo.SeatHoloRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0131 Amendment 1: while the seat's HUD is up, the cockpit owns the screen. The hotbar, the experience bar, the
 * held item's name and the crosshair (the HUD draws its own reticle) step aside; health, air and chat stay, because
 * a seated pilot still breathes and is still talked to.
 */
@Mixin(Gui.class)
public abstract class GuiSeatMixin {

    @Inject(method = "renderHotbar", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noHotbarInTheCockpit(float partialTick, GuiGraphics graphics, CallbackInfo callback) {
        if (SeatHoloRenderer.cockpitHud() || FighterPilot.active()) {
            callback.cancel();
        }
    }

    @Inject(method = "renderExperienceBar", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noExperienceInTheCockpit(GuiGraphics graphics, int x, CallbackInfo callback) {
        if (SeatHoloRenderer.cockpitHud() || FighterPilot.active()) {
            callback.cancel();
        }
    }

    @Inject(method = "renderSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noItemNameInTheCockpit(GuiGraphics graphics, CallbackInfo callback) {
        if (SeatHoloRenderer.cockpitHud() || FighterPilot.active()) {
            callback.cancel();
        }
    }

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noCrosshairInTheCockpit(GuiGraphics graphics, CallbackInfo callback) {
        if (SeatHoloRenderer.cockpitHud() || FighterPilot.active()) {
            callback.cancel();
        }
    }
}
