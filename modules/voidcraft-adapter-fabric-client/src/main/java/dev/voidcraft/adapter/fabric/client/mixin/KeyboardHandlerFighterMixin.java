package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Retains physical scan codes alongside vanilla's symbolic-key event dispatch. */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerFighterMixin {

    @Inject(method = "keyPress", at = @At("HEAD"))
    private void voidcraft$scanCode(long window, int key, int scanCode, int action, int modifiers,
            CallbackInfo callback) {
        if (action != 0) {
            Gamepad.keyboard();
        }
        FighterFlightInput.keyEvent(window, key, scanCode, action);
    }
}
