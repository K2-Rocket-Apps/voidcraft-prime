package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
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

/** ADR-0130 D6: while seated, the wheel moves the throttle lever rather than the hotbar. */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerSeatMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void voidcraft$keyboardHelmKeepsCursorFree(CallbackInfo callback) {
        if (FighterFlightInput.freeCursor()) {
            callback.cancel();
        }
    }

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void voidcraft$keyboardHelmButtons(long window, int button, int action, int modifiers,
            CallbackInfo callback) {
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
        if (window == minecraft.getWindow().getWindow() && SeatInput.scrolled(yOffset)) {
            callback.cancel();
        }
    }
}
