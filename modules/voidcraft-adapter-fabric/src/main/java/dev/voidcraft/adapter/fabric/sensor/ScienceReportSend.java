package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Queues one reliable Science-picture update on Fabric's play channel. */
public final class ScienceReportSend {

    private ScienceReportSend() {
    }

    public static boolean report(ServerPlayer player, ScienceProjection report) {
        if (player == null || !ServerPlayNetworking.canSend(player, ScienceReportPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        ScienceReportPacket.write(buf, report);
        ServerPlayNetworking.send(player, ScienceReportPacket.CHANNEL, buf);
        return true;
    }
}
