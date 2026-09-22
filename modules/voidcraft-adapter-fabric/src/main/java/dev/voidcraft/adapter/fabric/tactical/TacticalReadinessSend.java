package dev.voidcraft.adapter.fabric.tactical;

import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Queues one reliable tactical readiness update on Fabric's play channel.
 *
 * <p>An encode that does not fit is a refusal the coordinator retries, not a crash, and it is
 * logged — the same terms {@code BridgeReadoutSend} states.
 */
public final class TacticalReadinessSend {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/tactical-readiness");

    private TacticalReadinessSend() {
    }

    /**
     * Queues one report.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @param report the report
     * @return whether the channel accepted it
     */
    public static boolean report(ServerPlayer player, long shipId, TacticalReadinessProjection report) {
        return send(player, TacticalReadinessPacket.Payload.report(shipId, report));
    }

    /**
     * Queues one entitlement removal.
     *
     * @param player the addressed client
     * @param shipId the id that client holds for the ship
     * @return whether the channel accepted it
     */
    public static boolean clear(ServerPlayer player, long shipId) {
        return send(player, TacticalReadinessPacket.Payload.clear(shipId));
    }

    private static boolean send(ServerPlayer player, TacticalReadinessPacket.Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, TacticalReadinessPacket.CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        try {
            TacticalReadinessPacket.write(buf, payload);
        } catch (RuntimeException refused) {
            LOGGER.error(
                    "Voidcraft tactical readiness for {} could not be encoded and was not queued",
                    player.getGameProfile().getName(), refused);
            return false;
        }
        ServerPlayNetworking.send(player, TacticalReadinessPacket.CHANNEL, buf);
        return true;
    }
}
