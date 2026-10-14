package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ADR-0126 D6: while seated, the wheel moves the throttle lever rather than the hotbar. */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerSeatMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void voidcraft$wheelIsTheThrottle(long window, double xOffset, double yOffset, CallbackInfo callback) {
        if (window == minecraft.getWindow().getWindow() && SeatInput.scrolled(yOffset)) {
            callback.cancel();
        }
    }
}
