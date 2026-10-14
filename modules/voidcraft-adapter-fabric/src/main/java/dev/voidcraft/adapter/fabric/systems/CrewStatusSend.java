package dev.voidcraft.adapter.fabric.systems;

import dev.voidcraft.contract.systems.CrewStatusProjection;
import java.util.Optional;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Queues one reliable crew status update on Fabric's play channel (ADR-0127 Amendment 3). */
public final class CrewStatusSend {

    private CrewStatusSend() {
    }

    /**
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @param status the status
     * @return whether the channel accepted it
     */
    public static boolean status(ServerPlayer player, long shipId, CrewStatusProjection status) {
        return send(player, new CrewStatusPacket.Payload(shipId, Optional.of(status)));
    }

    /**
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @return whether the channel accepted it
     */
    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, new CrewStatusPacket.Payload(shipId, Optional.empty()));
    }

    private static boolean send(ServerPlayer player, CrewStatusPacket.Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, CrewStatusPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        CrewStatusPacket.write(buf, payload);
        ServerPlayNetworking.send(player, CrewStatusPacket.CHANNEL, buf);
        return true;
    }
}
