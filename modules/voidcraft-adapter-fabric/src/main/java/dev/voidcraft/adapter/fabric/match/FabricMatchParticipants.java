package dev.voidcraft.adapter.fabric.match;

import dev.voidcraft.application.match.MatchParticipantPort;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The match runtime's participants (Issue #313) over the server's player list.
 *
 * <p>A participant's own game mode is never what the server saves while they are in a match: one who leaves is
 * given it back before they are saved, and put in the match's mode again if they rejoin while the match still holds
 * them. A crash mid-match therefore cannot leave anybody stuck in Adventure, and a reset while they are offline
 * needs nothing more from them.
 */
public final class FabricMatchParticipants implements MatchParticipantPort {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-match");

    /** The participants of the most recent server, for the connection hooks; replaced, never cleared. */
    private static volatile FabricMatchParticipants current;

    private static boolean hooksRegistered;

    private final MinecraftServer server;

    /** One held participant: the mode they had, and the mode the match holds them in. */
    private record Held(GameType own, GameType match) {
    }

    private final Map<UUID, Held> held = new HashMap<>();

    /**
     * @param server the server whose players take part
     */
    public FabricMatchParticipants(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
        registerHooks();
        current = this;
    }

    private static synchronized void registerHooks() {
        if (hooksRegistered) {
            return;
        }
        hooksRegistered = true;
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            FabricMatchParticipants participants = current;
            if (participants != null && participants.server == server) {
                participants.leaving(handler.getPlayer());
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            FabricMatchParticipants participants = current;
            if (participants != null && participants.server == server) {
                participants.joined(handler.getPlayer());
            }
        });
    }

    private void leaving(ServerPlayer player) {
        Held mode = held.get(player.getUUID());
        if (mode != null) {
            player.setGameMode(mode.own());
            LOGGER.info("match participant {} left; game mode {} put back before they are saved",
                    player.getGameProfile().getName(), mode.own().getName());
        }
    }

    private void joined(ServerPlayer player) {
        Held mode = held.get(player.getUUID());
        if (mode != null) {
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
                Held still = held.get(player.getUUID());
                if (online != null && still != null) {
                    online.setGameMode(still.match());
                    online.sendSystemMessage(Component.literal("You are back in the match."));
                }
            });
        }
    }

    @Override
    public boolean online(UUID player) {
        return server.getPlayerList().getPlayer(player) != null;
    }

    @Override
    public void tell(UUID player, String line) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            online.sendSystemMessage(Component.literal(line));
        }
    }

    @Override
    public Optional<String> holdGameMode(UUID player, String mode) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return Optional.empty();
        }
        GameType match = GameType.byName(mode, GameType.ADVENTURE);
        if (match == GameType.CREATIVE) {
            throw new IllegalArgumentException("a match never puts a participant in Creative (ADR-0120 D8)");
        }
        GameType own = online.gameMode.getGameModeForPlayer();
        held.putIfAbsent(player, new Held(own, match));
        online.setGameMode(match);
        return Optional.of(held.get(player).own().getName());
    }

    @Override
    public boolean restoreGameMode(UUID player) {
        Held mode = held.remove(player);
        if (mode == null) {
            return true;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            // They were given it back when they left, before they were saved.
            return false;
        }
        online.setGameMode(mode.own());
        return true;
    }

    @Override
    public Optional<String> gameMode(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        return online == null ? Optional.empty() : Optional.of(online.gameMode.getGameModeForPlayer().getName());
    }
}
