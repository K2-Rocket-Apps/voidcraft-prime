package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The server's own clock for the warp follow's lease (ADR-0171 Amendment 8): it sends its time of day once a second,
 * and a stalled or paused server sends none. The handler runs first on the network thread, where it only reschedules
 * itself and never reaches its end; at its end it is on the client thread.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerWarpLeaseMixin {

    @Inject(method = "handleSetTime", at = @At("TAIL"))
    private void voidcraft$aServerSecond(ClientboundSetTimePacket packet, CallbackInfo callback) {
        WarpClient.serverSecond();
    }
}
