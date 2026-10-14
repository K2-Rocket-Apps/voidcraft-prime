package dev.voidcraft.adapter.fabric.match;

import dev.voidcraft.contract.match.MatchResultsProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Sends a frozen public result once to an addressed participant, including a spectator. */
public final class MatchResultsSend {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/match-results");

    private MatchResultsSend() {
    }

    /** @return whether the addressed client's channel accepted the result */
    public static boolean send(ServerPlayer player, MatchResultsProjection results) {
        if (player == null || !ServerPlayNetworking.canSend(player, MatchResultsPacket.CHANNEL)) {
            return false;
        }
        var buffer = PacketByteBufs.create();
        try {
            MatchResultsPacket.write(buffer, results);
        } catch (RuntimeException failure) {
            buffer.release();
            LOGGER.error("Match results for {} were not queued", player.getGameProfile().getName(), failure);
            return false;
        }
        ServerPlayNetworking.send(player, MatchResultsPacket.CHANNEL, buffer);
        return true;
    }
}
