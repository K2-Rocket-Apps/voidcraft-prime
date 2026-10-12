package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.contract.space.SkyProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Queues one reliable sky projection on Fabric's play channel. */
public final class SkyProjectionSend {

    private SkyProjectionSend() {
    }

    /**
     * @param player the observer
     * @param sky the projection the space service decided they are owed
     * @return the payload bytes queued, or {@code -1} when the client cannot receive the channel
     */
    public static int send(ServerPlayer player, SkyProjection sky) {
        if (player == null || !ServerPlayNetworking.canSend(player, SkyProjectionPacket.CHANNEL)) {
            return -1;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        int bytes = SkyProjectionPacket.write(buf, sky);
        ServerPlayNetworking.send(player, SkyProjectionPacket.CHANNEL, buf);
        return bytes;
    }
}
