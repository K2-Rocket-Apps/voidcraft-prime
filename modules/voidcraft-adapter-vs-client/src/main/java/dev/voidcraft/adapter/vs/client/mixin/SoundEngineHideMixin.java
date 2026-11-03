package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0148 D11: a positioned sound that starts on or in a camouflaged or cloaked ship is not played for a player
 * outside her: her crew's footsteps, her doors, a block broken or placed aboard, an engine starting. A sound already
 * playing when she is hidden runs out on its own; the loops Voidcraft keeps (thrusters, tractors) are wound down by
 * their own clients.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineHideMixin {

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noSoundFromStealthedShip(SoundInstance sound, CallbackInfo callback) {
        if (sound == null || sound.isRelative() || sound.getAttenuation() == SoundInstance.Attenuation.NONE) {
            return;
        }
        if (VsShipHide.hidesPoint(Minecraft.getInstance().level, sound.getX(), sound.getY(), sound.getZ())) {
            callback.cancel();
        }
    }
}
