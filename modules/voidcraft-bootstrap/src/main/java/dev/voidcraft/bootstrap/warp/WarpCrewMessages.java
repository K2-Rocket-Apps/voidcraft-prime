package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.bootstrap.engine.CrewedShips;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Tells a ship's crew what her warp drive did (Issue #43, ADR-0171 D7): every player the server holds aboard her, and
 * nobody else, gets the line in chat, so the drive's every transition is visible to the crew and to no one outside.
 * It is also the text alternative to the HUD's warp strip.
 */
public final class WarpCrewMessages {

    private WarpCrewMessages() {
    }

    /**
     * @param server the server
     * @param ships who is aboard which ship
     * @param ship the ship
     * @param text the line
     */
    public static void send(MinecraftServer server, CrewedShips ships, ShipKey ship, String text) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<ShipKey> aboard = ships.shipCarrying(player);
            if (aboard.isPresent() && aboard.get().equals(ship)) {
                dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, text);
            }
        }
    }
}
