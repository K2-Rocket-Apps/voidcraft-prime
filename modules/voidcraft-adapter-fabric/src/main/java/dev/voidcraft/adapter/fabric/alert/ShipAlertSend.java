package dev.voidcraft.adapter.fabric.alert;

import dev.voidcraft.contract.alert.ShipAlertProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side send helper for {@link ShipAlertPacket}, mirroring {@code BridgeReadoutSend}.
 *
 * <p>A client that has not declared the channel, or a projection the codec refuses, is a {@code
 * false} return — a dropped delivery the coordinator retries at the next interval, never a
 * thrown exception inside the server tick.
 */
public final class ShipAlertSend {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/ship-alerts");

    private ShipAlertSend() {
    }

    /**
     * Queues one projection.
     *
     * @param player the receiving player
     * @param shipId the id the player's client holds for the ship
     * @param projection the stamped projection
     * @return whether it was queued
     */
    public static boolean projection(ServerPlayer player, long shipId, ShipAlertProjection projection) {
        return send(player, ShipAlertPacket.Payload.projection(shipId, projection));
    }

    /**
     * Queues one removal.
     *
     * @param player the receiving player
     * @param shipId the id the player's client holds for the ship
     * @return whether it was queued
     */
    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, ShipAlertPacket.Payload.clear(shipId));
    }

    private static boolean send(ServerPlayer player, ShipAlertPacket.Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, ShipAlertPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        try {
            ShipAlertPacket.write(buf, payload);
        } catch (RuntimeException refused) {
            LOGGER.error("Voidcraft ship alerts for {} could not be encoded and were not queued",
                    player.getGameProfile().getName(), refused);
            return false;
        }
        ServerPlayNetworking.send(player, ShipAlertPacket.CHANNEL, buf);
        return true;
    }
}
