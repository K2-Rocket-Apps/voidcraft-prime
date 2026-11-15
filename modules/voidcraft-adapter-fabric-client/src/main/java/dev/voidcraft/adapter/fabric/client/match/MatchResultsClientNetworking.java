package dev.voidcraft.adapter.fabric.client.match;

import dev.voidcraft.adapter.fabric.match.MatchResultsPacket;
import dev.voidcraft.contract.match.MatchResultsProjection;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Decodes bounded authoritative results off-thread and opens the display on Minecraft's client thread. */
public final class MatchResultsClientNetworking {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/match-results-client");
    private static UUID lastMatch;

    private MatchResultsClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(MatchResultsPacket.CHANNEL, (client, handler, buffer, sender) -> {
            MatchResultsProjection result;
            try {
                result = MatchResultsPacket.read(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected malformed match results", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler || result.matchId().equals(lastMatch)) {
                    return;
                }
                lastMatch = result.matchId();
                // The summary remains in chat if opening the panel fails, or once the player closes it.
                if (client.player != null) {
                    client.player.displayClientMessage(Component.literal("Match " + result.outcome() + ": "
                            + result.cause() + (result.winner() < 0 ? "" : " (Side "
                            + (result.winner() == 0 ? "A" : "B") + ")")), false);
                }
                try {
                    client.setScreen(new MatchResultsScreen(result));
                } catch (RuntimeException failure) {
                    LOGGER.error("Could not open the results screen; the chat summary is still available", failure);
                }
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> lastMatch = null));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> lastMatch = null));
    }
}
