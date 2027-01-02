package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0130 D6: while seated, the wheel moves the throttle lever rather than the hotbar. While the Warp camera is open
 * ({@link WarpInputGate}) the mouse neither turns the player nor scrolls anything: the pilot is only watching.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerSeatMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private double xpos;

    @Shadow
    private double ypos;

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void voidcraft$physicalMovement(long window, double x, double y, CallbackInfo callback) {
        if (window == minecraft.getWindow().getWindow() && Gamepad.keepsPointer(x, y)) {
            if (minecraft.screen == null) {
                // Where the mouse is now, though it turns nothing: else taking it up again would turn the view by every
                // small nudge since. In a screen the pad's own cursor is kept there.
                xpos = x;
                ypos = y;
            }
            callback.cancel();
        }
    }

    /** The pad turns the view here too: in every drawn frame, never in the 20 ticks a second. */
    @Inject(method = "turnPlayer", at = @At("HEAD"))
    private void voidcraft$padFrame(CallbackInfo callback) {
        Gamepad.frame();
    }

    @Inject(method = "turnPlayer", at = @At("HEAD"))
    private void voidcraft$noLookFromTheWarpView(CallbackInfo callback) {
        // The movement is thrown away, not saved up: closing the view must not swing the player round.
        if (WarpInputGate.holds()) {
            accumulatedDX = 0.0;
            accumulatedDY = 0.0;
        }
    }

    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void voidcraft$keyboardHelmKeepsCursorFree(CallbackInfo callback) {
        if (FighterFlightInput.freeCursor()) {
            callback.cancel();
        }
    }

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void voidcraft$keyboardHelmButtons(long window, int button, int action, int modifiers,
            CallbackInfo callback) {
        if (action == GLFW.GLFW_PRESS) {
            Gamepad.keyboard();
        }
        if (window == minecraft.getWindow().getWindow() && FighterFlightInput.freeCursor() && button >= 0) {
            // Vanilla otherwise spends the first click capturing the pointer. Keep the seat's normal weapon
            // mappings working, with no special fire command or authority path.
            InputConstants.Key key = InputConstants.Type.MOUSE.getOrCreate(button);
            KeyMapping.set(key, action == GLFW.GLFW_PRESS);
            if (action == GLFW.GLFW_PRESS) {
                KeyMapping.click(key);
            }
            callback.cancel();
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void voidcraft$wheelIsTheThrottle(long window, double xOffset, double yOffset, CallbackInfo callback) {
        Gamepad.keyboard();
        if (window == minecraft.getWindow().getWindow() && (WarpInputGate.holds()
                || FighterPilot.scrolled(yOffset) || SeatInput.scrolled(yOffset))) {
            callback.cancel();
        }
    }
}
