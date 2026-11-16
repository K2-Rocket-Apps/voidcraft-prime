package dev.voidcraft.adapter.fabric.planet;

import java.util.Objects;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Issue #39's two player-facing words: an approach region on the action bar, and a quarantine disconnect. */
public final class PlanetPlayers {
    private PlanetPlayers() { }

    /** Server-authored region feedback, derived from the committed approach state. */
    public static void actionBar(ServerPlayer player, String line) {
        Objects.requireNonNull(player, "player").displayClientMessage(Component.literal(line), true);
    }

    /** Disconnects a player with the stated reason. */
    public static void disconnect(ServerPlayer player, String reason) {
        Objects.requireNonNull(player, "player").connection.disconnect(Component.literal(reason));
    }
}
