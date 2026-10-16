package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Queues one reliable contact shell on Fabric's play channel (ADR-0133). */
public final class HullSilhouetteSend {

    private HullSilhouetteSend() {
    }

    /**
     * @param player the observer the shell was decided for
     * @param silhouette the shell
     * @return whether it was queued
     */
    public static boolean send(ServerPlayer player, HullSilhouetteProjection silhouette) {
        if (player == null || !ServerPlayNetworking.canSend(player, HullSilhouettePacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        HullSilhouettePacket.write(buf, silhouette);
        ServerPlayNetworking.send(player, HullSilhouettePacket.CHANNEL, buf);
        return true;
    }
}
