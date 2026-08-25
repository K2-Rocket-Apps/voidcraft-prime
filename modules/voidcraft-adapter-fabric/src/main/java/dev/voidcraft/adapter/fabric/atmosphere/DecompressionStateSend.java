package dev.voidcraft.adapter.fabric.atmosphere;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Queues one reliable role-scoped decompression state update on Fabric's play channel. */
public final class DecompressionStateSend {

    private DecompressionStateSend() {
    }

    public static boolean state(
            ServerPlayer player, long shipId, DecompressionShipProjection projection) {
        return send(player, DecompressionStatePacket.Payload.state(shipId, projection));
    }

    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, DecompressionStatePacket.Payload.clear(shipId));
    }

    private static boolean send(ServerPlayer player, DecompressionStatePacket.Payload payload) {
        if (player == null
                || !ServerPlayNetworking.canSend(player, DecompressionStatePacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        DecompressionStatePacket.write(buf, payload);
        ServerPlayNetworking.send(player, DecompressionStatePacket.CHANNEL, buf);
        return true;
    }
}
