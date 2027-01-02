package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.bugreport.BugRecorderClient;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0159 D1: the one door the Bug Recorder watches. Every console press, block use, {@code voidcraft:} payload and
 * command a player sends leaves through {@code send}; the recorder notes it and, when recording, sends the action's
 * tag ahead of it. It never changes or stops a packet.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerBugRecorderMixin {

    // #1108. HEAD hooks can send a nested pose packet. Tag the click after its pose
    // so the server associates each action with the packet that actually follows it.
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void voidcraft$recordWhatLeaves(Packet<?> packet, CallbackInfo callback) {
        if (BugRecorderClient.recording()) {
            BugRecorderClient.outgoing(packet);
        }
    }
}
