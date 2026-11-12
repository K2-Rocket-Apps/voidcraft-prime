package dev.voidcraft.adapter.fabric.tractor;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends one ship's visible tractor beams to the clients that may draw them (ADR-0073 D1).
 *
 * <p>The interest rule is the exhaust channel's, applied through
 * {@link ThrusterPlumeBroadcast#withinInterestOfAny}: a {@value ThrusterPlumeBroadcast#INTEREST_RADIUS_METRES}
 * metre sphere in the ship's dimension, measured from both ends of every beam — the emitter and the
 * latch point — so a player standing on either hull is told, however long the beam. A beam is light
 * between two hulls: anyone near either end can see it, and nothing it carries is more than that.
 */
public final class TractorBeamBroadcast {

    private TractorBeamBroadcast() {
    }

    /**
     * Sends one ship's beam set to every player near one of its beams' ends.
     *
     * @param server the running server
     * @param dimensionNamespace the source ship's dimension namespace
     * @param dimensionPath the source ship's dimension path
     * @param endsWorldXyz both ends of every beam in world space, three doubles per point; the source
     *     ship's anchor when the set is empty
     * @param payload the set
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double[] endsWorldXyz,
            TractorBeamPacket.Payload payload) {
        if (server == null || dimensionNamespace == null || dimensionPath == null || payload == null) {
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
            if (!dimension.equals(player.level().dimension().location())
                    || !ThrusterPlumeBroadcast.withinInterestOfAny(endsWorldXyz, player.getX(), player.getY(),
                            player.getZ())
                    || !ServerPlayNetworking.canSend(player, TractorBeamPacket.CHANNEL)) {
                continue;
            }
            // ADR-0148: the beams of a ship hidden from this player (cloaked or camouflaged, and the player not
            // aboard) are not told to them: they are sent her empty set, which cuts a beam they already draw and
            // carries no position.
            boolean hidden = dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.hiddenFrom(payload.sourceId(),
                    player);
            FriendlyByteBuf buf = PacketByteBufs.create();
            TractorBeamPacket.write(buf, hidden ? new TractorBeamPacket.Payload(payload.sourceId(), java.util.List.of())
                    : payload);
            ServerPlayNetworking.send(player, TractorBeamPacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
