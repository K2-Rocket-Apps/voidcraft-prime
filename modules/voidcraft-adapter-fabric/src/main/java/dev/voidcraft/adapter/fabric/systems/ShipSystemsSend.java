package dev.voidcraft.adapter.fabric.systems;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Queues one reliable ship systems update on Fabric's play channel.
 *
 * <p>An encode that does not fit is a refusal the coordinator retries, not a crash, and it is
 * logged — the same terms {@code TacticalReadinessSend} states.
 */
public final class ShipSystemsSend {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/ship-systems");

    private ShipSystemsSend() {
    }

    /**
     * Queues one projection.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @param projection the projection
     * @return whether the channel accepted it
     */
    public static boolean projection(ServerPlayer player, long shipId, ShipSystemsProjection projection) {
        return send(player, ShipSystemsPacket.Payload.projection(shipId, projection));
    }

    /**
     * Queues one entitlement removal.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @return whether the channel accepted it
     */
    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, ShipSystemsPacket.Payload.clear(shipId));
    }

    private static boolean send(ServerPlayer player, ShipSystemsPacket.Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, ShipSystemsPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        try {
            ShipSystemsPacket.write(buf, payload);
        } catch (RuntimeException refused) {
            LOGGER.error(
                    "Voidcraft ship systems display for {} could not be encoded and was not queued",
                    player.getGameProfile().getName(), refused);
            return false;
        }
        ServerPlayNetworking.send(player, ShipSystemsPacket.CHANNEL, buf);
        return true;
    }
}
