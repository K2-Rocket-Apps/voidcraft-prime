package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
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
    public static void send(MinecraftServer server, VsShipAdapter ships, ShipKey ship, String text) {
        Component line = Component.literal("[WARP] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(text).withStyle(ChatFormatting.WHITE));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<ShipKey> aboard = ships.shipCarrying(player);
            if (aboard.isPresent() && aboard.get().equals(ship)) {
                player.sendSystemMessage(line);
            }
        }
    }
}
