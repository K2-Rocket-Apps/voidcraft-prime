package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fighter Shift is reserved; the explicit exit binding retains the server's vanilla-sneak failsafe. */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputFighterMixin extends Input {
    @Inject(method = "tick", at = @At("TAIL"))
    private void voidcraft$dedicatedFighterExit(boolean slowDown, float multiplier, CallbackInfo callback) {
        Gamepad.move(this, slowDown, multiplier);
        if (FighterPilot.active()) {
            // SHIFT is her boost: it must not stand the pilot up.
            shiftKeyDown = false;
        } else if (FighterFlightInput.active()) {
            shiftKeyDown = FighterFlightInput.exitHeld();
        }
    }
}
