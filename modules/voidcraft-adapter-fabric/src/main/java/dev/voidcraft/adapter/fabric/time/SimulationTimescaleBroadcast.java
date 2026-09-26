package dev.voidcraft.adapter.fabric.time;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Tells every connected client the developer simulation timescale when it changes, and a joining
 * client what it currently is (ADR-0059). Server-thread confined; one per server run.
 */
public final class SimulationTimescaleBroadcast {

    private int published = SimulationTimescalePacket.NORMAL_THOUSANDTHS;

    /**
     * Sends the scale to every player when it differs from the last one sent. Cheap when it has
     * not changed, so it is called once per server tick.
     *
     * @param server the server
     * @param thousandths the scale in force
     */
    public void publish(MinecraftServer server, int thousandths) {
        if (thousandths == published) {
            return;
        }
        published = thousandths;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player, thousandths);
        }
    }

    /**
     * Sends the scale in force to one joining player, unless it is the production rate a client
     * already assumes.
     *
     * @param player the player
     */
    public void join(ServerPlayer player) {
        if (published != SimulationTimescalePacket.NORMAL_THOUSANDTHS) {
            send(player, published);
        }
    }

    private static void send(ServerPlayer player, int thousandths) {
        if (player == null || !ServerPlayNetworking.canSend(player, SimulationTimescalePacket.CHANNEL)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        SimulationTimescalePacket.write(buf, thousandths);
        ServerPlayNetworking.send(player, SimulationTimescalePacket.CHANNEL, buf);
    }
}
