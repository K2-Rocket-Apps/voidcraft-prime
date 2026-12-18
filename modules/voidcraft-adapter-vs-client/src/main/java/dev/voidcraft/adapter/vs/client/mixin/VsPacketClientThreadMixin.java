package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.VsClientDelivery;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * VS 2.4.11 can call Entity.setPos from its client motion receiver. That
 * changes entity sections while client collision queries iterate them.
 * Run before Fabric's cancellable priority-999 receiver, which otherwise
 * bypasses the vanilla thread check in the body of handleCustomPayload.
 * Leave the payload unread for Fabric on the client thread.
 */
@Mixin(value = ClientPacketListener.class, priority = 900)
public abstract class VsPacketClientThreadMixin {
    @Inject(method = "handleCustomPayload", at = @At("HEAD"))
    private void voidcraft$deliverShipMotion(ClientboundCustomPayloadPacket packet, CallbackInfo ci) {
        VsClientDelivery.route(packet, (ClientPacketListener) (Object) this, Minecraft.getInstance());
    }
}
