package dev.voidcraft.adapter.fabric.gravity.mixin;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #513: hears every position packet the server sends a player, after it is queued, so that what the
 * gravity hook sends next reaches the client behind it.
 *
 * <p>The send is the one point every server move passes: vanilla's {@code teleport}, and Valkyrien Skies'
 * own replacement of it for a target in a shipyard, which cancels vanilla's method at its head and would
 * skip an injection at its tail. Both have set the player's new position before they send.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerGravityMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("TAIL"))
    private void voidcraft$serverMovedThePlayer(Packet<?> packet, PacketSendListener listener,
            CallbackInfo callback) {
        if (packet instanceof ClientboundPlayerPositionPacket) {
            CrewGravityServerMoves.moved(player);
        }
    }
}
