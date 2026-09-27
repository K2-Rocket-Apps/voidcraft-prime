package dev.voidcraft.adapter.fabric.tactical;

import dev.voidcraft.contract.tactical.FireResultProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Queues one reliable fire-result update on Fabric's play channel.
 *
 * <p>An encode that does not fit is a refusal the coordinator retries, not a crash, and it is
 * logged — the same terms {@code BridgeReadoutSend} states.
 */
public final class FireResultSend {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/fire-result");

    private FireResultSend() {
    }

    /**
     * Queues one seat's results.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @param results the results
     * @return whether the channel accepted it
     */
    public static boolean results(ServerPlayer player, long shipId, FireResultProjection results) {
        return send(player, FireResultPacket.Payload.results(shipId, results));
    }

    /**
     * Queues one entitlement removal.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @return whether the channel accepted it
     */
    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, FireResultPacket.Payload.clear(shipId));
    }

    private static boolean send(ServerPlayer player, FireResultPacket.Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, FireResultPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        try {
            FireResultPacket.write(buf, payload);
        } catch (RuntimeException refused) {
            LOGGER.error(
                    "Voidcraft fire results for {} could not be encoded and was not queued",
                    player.getGameProfile().getName(), refused);
            return false;
        }
        ServerPlayNetworking.send(player, FireResultPacket.CHANNEL, buf);
        return true;
    }
}
