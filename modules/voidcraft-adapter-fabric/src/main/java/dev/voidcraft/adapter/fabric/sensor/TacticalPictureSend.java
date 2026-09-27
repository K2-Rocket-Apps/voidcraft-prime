package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import java.util.Optional;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Queues one reliable bridge-tactical-picture update, or its clear, on Fabric's play channel. */
public final class TacticalPictureSend {

    private TacticalPictureSend() {
    }

    /**
     * @param player the reader
     * @param engineShipId the ship's engine id on the reader's client
     * @param picture the picture
     * @return whether it was queued
     */
    public static boolean picture(ServerPlayer player, long engineShipId, TacticalPictureProjection picture) {
        return send(player, engineShipId, Optional.of(picture));
    }

    /**
     * @param player the former reader
     * @param engineShipId the ship's engine id, or zero when it is no longer known
     * @return whether it was queued
     */
    public static boolean clear(ServerPlayer player, long engineShipId) {
        return send(player, engineShipId, Optional.empty());
    }

    private static boolean send(ServerPlayer player, long engineShipId, Optional<TacticalPictureProjection> picture) {
        if (player == null || !ServerPlayNetworking.canSend(player, TacticalPicturePacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        TacticalPicturePacket.write(buf, engineShipId, picture);
        ServerPlayNetworking.send(player, TacticalPicturePacket.CHANNEL, buf);
        return true;
    }
}
