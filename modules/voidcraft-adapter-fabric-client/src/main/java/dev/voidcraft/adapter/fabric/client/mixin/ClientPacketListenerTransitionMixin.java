package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.space.TransitionFrame;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0126 D8: keeps the last frame before a change of dimension into or out of space, so the loading screen can
 * show it instead of dirt. The handler runs first on the network thread, where it only reschedules itself;
 * {@link TransitionFrame#capture} does nothing off the render thread.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerTransitionMixin {

    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void voidcraft$keepTheLastFrame(ClientboundRespawnPacket packet, CallbackInfo callback) {
        TransitionFrame.capture(packet.getDimension());
    }
}
