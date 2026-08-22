package dev.voidcraft.adapter.fabric.weapon;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends resolved fire attempts to the clients that may draw them, mirroring
 * {@code ShieldImpactBroadcast} exactly: a distance sphere in the firing ship's dimension, and
 * nothing more — no occlusion test, no frustum test, no per-player tracking test.
 */
public final class WeaponFireBroadcast {

    /**
     * How far from a shot a client is told about it, in metres. Twelve chunks, matching
     * {@code ShieldImpactBroadcast}'s own bound: comfortably inside any server's entity tracking
     * range, so a client told about a tracer already has the ship loaded to draw it on.
     */
    public static final double INTEREST_RADIUS_METRES = 192.0;

    private WeaponFireBroadcast() {
    }

    /**
     * Sends one fire event to every player within {@link #INTEREST_RADIUS_METRES} of it in the
     * given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the firing ship's dimension namespace
     * @param dimensionPath the firing ship's dimension path
     * @param worldX the shot origin's world x
     * @param worldY the shot origin's world y
     * @param worldZ the shot origin's world z
     * @param payload the fire event
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            WeaponFirePacket.Payload payload) {
        if (server == null || dimensionNamespace == null || dimensionPath == null
                || payload == null) {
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
            if (!ServerPlayNetworking.canSend(player, WeaponFirePacket.CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            WeaponFirePacket.write(buf, payload);
            ServerPlayNetworking.send(player, WeaponFirePacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
