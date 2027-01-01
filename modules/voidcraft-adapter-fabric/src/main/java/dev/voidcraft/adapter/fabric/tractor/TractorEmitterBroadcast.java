package dev.voidcraft.adapter.fabric.tractor;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.model.tractor.TractorGroupCue;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends one ship's emitter states, or one group event, to the clients that may draw them (tractor v2).
 *
 * <p>The interest rule is the beam's ({@link TractorBeamBroadcast}): players in the ship's dimension within
 * {@value ThrusterPlumeBroadcast#INTEREST_RADIUS_METRES} m of any of the given points (each emitter, and for an
 * event both hulls). A player from whom the source ship is hidden (ADR-0148: cloaked or camouflaged, and not
 * aboard) is sent her empty emitter set and none of her group events.
 */
public final class TractorEmitterBroadcast {

    private TractorEmitterBroadcast() {
    }

    /**
     * Sends one ship's emitter states.
     *
     * @param server the running server
     * @param dimensionNamespace the ship's dimension namespace
     * @param dimensionPath the ship's dimension path
     * @param pointsWorldXyz the points interest is measured from, three doubles each
     * @param payload the states
     * @return how many players were told
     */
    public static int sendStates(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            double[] pointsWorldXyz, TractorEmitterStatePacket.Payload payload) {
        if (payload == null) {
            return 0;
        }
        return forEach(server, dimensionNamespace, dimensionPath, pointsWorldXyz, TractorEmitterStatePacket.CHANNEL,
                payload.sourceId(), (player, hidden) -> {
                    FriendlyByteBuf buf = PacketByteBufs.create();
                    TractorEmitterStatePacket.write(buf, hidden
                            ? new TractorEmitterStatePacket.Payload(payload.sourceId(), List.of()) : payload);
                    ServerPlayNetworking.send(player, TractorEmitterStatePacket.CHANNEL, buf);
                });
    }

    /**
     * Sends one group event.
     *
     * @param server the running server
     * @param dimensionNamespace the source ship's dimension namespace
     * @param dimensionPath the source ship's dimension path
     * @param pointsWorldXyz the points interest is measured from: the source's emitters and the target's anchor
     * @param cue the event
     * @return how many players were told
     */
    public static int sendCue(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            double[] pointsWorldXyz, TractorGroupCue cue) {
        if (cue == null) {
            return 0;
        }
        return forEach(server, dimensionNamespace, dimensionPath, pointsWorldXyz, TractorGroupEventPacket.CHANNEL,
                cue.sourceId(), (player, hidden) -> {
                    if (hidden) {
                        return;
                    }
                    FriendlyByteBuf buf = PacketByteBufs.create();
                    TractorGroupEventPacket.write(buf, cue);
                    ServerPlayNetworking.send(player, TractorGroupEventPacket.CHANNEL, buf);
                });
    }

    private interface PlayerSend {
        void send(ServerPlayer player, boolean hidden);
    }

    private static int forEach(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            double[] points, ResourceLocation channel, long sourceId, PlayerSend send) {
        if (server == null || dimensionNamespace == null || dimensionPath == null || points == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(dimensionNamespace, dimensionPath);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        int told = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())
                    || !ThrusterPlumeBroadcast.withinInterestOfAny(points, player.getX(), player.getY(), player.getZ())
                    || !ServerPlayNetworking.canSend(player, channel)) {
                continue;
            }
            boolean hidden = dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.hiddenFrom(sourceId, player);
            send.send(player, hidden);
            told++;
        }
        return told;
    }
}
