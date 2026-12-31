package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen;
import dev.voidcraft.adapter.fabric.client.warp.WarpCamera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #505 (ADR-0135 Amendment 3, B6): while the holographic Tactical console shows its View page, the view out is
 * the console's own glass, so the game's hotbar, experience bar, held item's name, crosshair and action-bar line are
 * not drawn, as for the command seat's HUD (GuiSeatMixin). The action-bar message is hidden, not cleared: it runs
 * out on its own timer as ever, and one still due when the page closes is shown. The tractor movie is a picture of
 * its own in the same way. Health and air are left alone. The
 * other pages cover the window.
 *
 * <p>The Warp camera's picture is a film and holds every key the hotbar shows (WarpViewInput), so it is bare the same
 * way; its own two lines and the warp strip are Voidcraft's.
 */
@Mixin(Gui.class)
public abstract class GuiTacticalViewMixin {

    @Shadow
    private int overlayMessageTime;

    /** The action-bar message's time left, held aside while the View page draws so it is hidden, not cleared. */
    @Unique
    private int voidcraft$heldOverlayTime = -1;

    private static boolean voidcraft$tacticalView() {
        return TacticalHoloScreen.showsView(Minecraft.getInstance().screen) || WarpCamera.on()
                || dev.voidcraft.adapter.fabric.client.tractor.look.TractorCamera.on();
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void voidcraft$noActionBarOverTheView(GuiGraphics graphics, float partialTick, CallbackInfo callback) {
        if (voidcraft$tacticalView() && overlayMessageTime > 0) {
            // The line a mod or the server writes over the action bar would land across the reticle. It is not drawn
            // this frame, and its timer is given back when the frame is done.
            voidcraft$heldOverlayTime = overlayMessageTime;
            overlayMessageTime = 0;
        }
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void voidcraft$actionBarBack(GuiGraphics graphics, float partialTick, CallbackInfo callback) {
        if (voidcraft$heldOverlayTime >= 0) {
            overlayMessageTime = voidcraft$heldOverlayTime;
            voidcraft$heldOverlayTime = -1;
        }
    }

    @Inject(method = "renderHotbar", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noHotbarOverTheView(float partialTick, GuiGraphics graphics, CallbackInfo callback) {
        if (voidcraft$tacticalView()) {
            callback.cancel();
        }
    }

    @Inject(method = "renderExperienceBar", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noExperienceOverTheView(GuiGraphics graphics, int x, CallbackInfo callback) {
        if (voidcraft$tacticalView()) {
            callback.cancel();
        }
    }

    @Inject(method = "renderSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noItemNameOverTheView(GuiGraphics graphics, CallbackInfo callback) {
        if (voidcraft$tacticalView()) {
            callback.cancel();
        }
    }

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noCrosshairOverTheView(GuiGraphics graphics, CallbackInfo callback) {
        if (voidcraft$tacticalView()) {
            callback.cancel();
        }
    }
}
