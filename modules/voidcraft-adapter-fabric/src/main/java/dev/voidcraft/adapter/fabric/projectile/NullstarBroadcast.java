package dev.voidcraft.adapter.fabric.projectile;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends Nullstar presentation packets to players within {@link #INTEREST_RADIUS_METRES} of the
 * event, matching other combat broadcasts' distance-sphere pattern (design A12: 512 m).
 */
public final class NullstarBroadcast {

    /** How far from a Nullstar event a client is told about it, in metres. */
    public static final double INTEREST_RADIUS_METRES = 512.0;

    private NullstarBroadcast() {
    }

    public static int broadcastDetonate(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            NullstarDetonatePacket.Payload payload) {
        return send(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ,
                NullstarDetonatePacket.CHANNEL, buf -> NullstarDetonatePacket.write(buf, payload));
    }

    public static int broadcastProgress(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            NullstarWaveProgressPacket.Payload payload) {
        return send(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ,
                NullstarWaveProgressPacket.CHANNEL, buf -> NullstarWaveProgressPacket.write(buf, payload));
    }

    public static int broadcastEnd(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            NullstarWaveEndPacket.Payload payload) {
        return send(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ,
                NullstarWaveEndPacket.CHANNEL, buf -> NullstarWaveEndPacket.write(buf, payload));
    }

    @FunctionalInterface
    private interface Writer {
        void write(FriendlyByteBuf buf);
    }

    private static int send(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            ResourceLocation channel,
            Writer writer) {
        if (server == null || dimensionNamespace == null || dimensionPath == null || writer == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(dimensionNamespace, dimensionPath);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        double radiusSquared = INTEREST_RADIUS_METRES * INTEREST_RADIUS_METRES;
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())) {
                continue;
            }
            if (player.distanceToSqr(worldX, worldY, worldZ) > radiusSquared) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, channel)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            writer.write(buf);
            ServerPlayNetworking.send(player, channel, buf);
            sent++;
        }
        return sent;
    }
}
