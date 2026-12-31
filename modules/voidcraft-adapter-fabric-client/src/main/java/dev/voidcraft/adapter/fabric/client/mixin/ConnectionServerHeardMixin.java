package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.warp.ServerHeard;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stamps every packet the server sends this client as it arrives, on the network thread, before anything handles it:
 * a warp's spin-up is held drawn while the server is heard from at all ({@link ServerHeard}). An integrated server's
 * own connections receive the other way, and are not stamped.
 */
@Mixin(Connection.class)
public abstract class ConnectionServerHeardMixin {

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"))
    private void voidcraft$heard(ChannelHandlerContext context, Packet<?> packet, CallbackInfo callback) {
        if (((Connection) (Object) this).getReceiving() == PacketFlow.CLIENTBOUND) {
            ServerHeard.stamp();
        }
    }
}
