package dev.voidcraft.adapter.fabric.damage;

import dev.voidcraft.adapter.fabric.defense.ExteriorVisibility;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends a committed punch-through to the clients that may draw it: the players in the struck ship's dimension within
 * {@link HullImpactBroadcast#INTEREST_RADIUS_METRES} of the strike on her shield or of the hull point, the same sphere
 * the hull and shield impacts use. A player whose client does not know the channel is skipped, and so is one from whom
 * the struck ship is hidden (ADR-0148), exactly as the hull impact's sparks are: a jet through her shield onto her
 * plating would show where she is.
 */
public final class PunchThroughBroadcast {

    private PunchThroughBroadcast() {
    }

    /**
     * Sends one punch-through.
     *
     * @param server the running server
     * @param dimensionNamespace the struck ship's dimension namespace
     * @param dimensionPath the struck ship's dimension path
     * @param strike the strike on her shield, world space: {@code {x, y, z}}
     * @param hull the hull point, world space: {@code {x, y, z}}
     * @param payload what is sent
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double[] strike,
            double[] hull,
            PunchThroughPacket.Payload payload) {
        if (server == null || dimensionNamespace == null || dimensionPath == null || strike == null
                || hull == null || strike.length != 3 || hull.length != 3 || payload == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(dimensionNamespace, dimensionPath);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())) {
                continue;
            }
            if (!HullImpactBroadcast.withinInterest(strike[0], strike[1], strike[2],
                            player.getX(), player.getY(), player.getZ())
                    && !HullImpactBroadcast.withinInterest(hull[0], hull[1], hull[2],
                            player.getX(), player.getY(), player.getZ())) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, PunchThroughPacket.CHANNEL)) {
                continue;
            }
            if (ExteriorVisibility.hiddenFrom(payload.shipId(), player)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            PunchThroughPacket.write(buf, payload);
            ServerPlayNetworking.send(player, PunchThroughPacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
