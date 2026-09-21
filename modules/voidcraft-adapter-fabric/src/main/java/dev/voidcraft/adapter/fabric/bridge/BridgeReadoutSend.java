package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Queues one reliable role-scoped bridge readout update on Fabric's play channel.
 *
 * <p>An encode that does not fit {@code BridgeReadoutPacket.MAX_ENCODED_BYTES} is a refusal, not a
 * crash. The {@code Sink} contract already says false means the channel could not queue this
 * delivery, and the coordinator leaves its cursor untouched and tries again next interval — so a
 * readout the codec cannot carry costs that seat its update and costs the server nothing. It is
 * logged rather than swallowed, because a seat that silently never updates is the failure mode
 * hardest to notice.
 */
public final class BridgeReadoutSend {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/bridge-readout");

    private BridgeReadoutSend() {
    }

    /**
     * Queues one readout.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @param readout the role-scoped readout
     * @return whether the channel accepted it
     */
    public static boolean readout(
            ServerPlayer player, long shipId, BridgeReadoutProjection readout) {
        return send(player, BridgeReadoutPacket.Payload.readout(shipId, readout));
    }

    /**
     * Queues one entitlement removal.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @return whether the channel accepted it
     */
    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, BridgeReadoutPacket.Payload.clear(shipId));
    }

    private static boolean send(ServerPlayer player, BridgeReadoutPacket.Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, BridgeReadoutPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        try {
            BridgeReadoutPacket.write(buf, payload);
        } catch (RuntimeException refused) {
            LOGGER.error(
                    "Voidcraft bridge readout for {} could not be encoded and was not queued",
                    player.getGameProfile().getName(), refused);
            return false;
        }
        ServerPlayNetworking.send(player, BridgeReadoutPacket.CHANNEL, buf);
        return true;
    }
}
