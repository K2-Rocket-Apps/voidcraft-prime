package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.personal.PersonalOptics;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0149 Amendment 2: through a phaser's scope the mouse turns the view as much less as the view is magnified, so
 * the reticle crosses a target at the speed it would unmagnified; and while the rifle is scoped the wheel steps the
 * scope's magnification instead of the hotbar.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerPersonalMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Inject(method = "turnPlayer", at = @At("HEAD"))
    private void voidcraft$steadyThroughTheScope(CallbackInfo callback) {
        double factor = PersonalOptics.mouseFactor();
        if (factor < 1.0) {
            accumulatedDX *= factor;
            accumulatedDY *= factor;
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void voidcraft$wheelStepsTheScope(long window, double xOffset, double yOffset, CallbackInfo callback) {
        // Under the Warp camera's view the wheel is nobody's: the seat's wheel mixin cancels it, and the scope must not
        // take it first.
        if (window == minecraft.getWindow().getWindow() && minecraft.screen == null && minecraft.getOverlay() == null
                && !WarpInputGate.holds() && PersonalOptics.scrolled(yOffset)) {
            callback.cancel();
        }
    }
}
