package dev.voidcraft.adapter.fabric.match;

import com.mojang.authlib.GameProfile;
import dev.voidcraft.application.match.MatchParticipantPort;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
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
 * <p>Every participant's own game mode is written to {@code <world>/voidcraft/match/held-game-modes.properties} the
 * moment the match takes it, and removed the moment it is given back. A participant who leaves is given it back
 * before they are saved, and put in the match's mode again if they rejoin while the match still holds them. Vanilla's
 * autosave can still save a connected participant in Adventure, so if the server dies mid-match the file survives
 * it: the next server reads it, and gives each player listed there their own mode back when they next join.
 */
public final class FabricMatchParticipants implements MatchParticipantPort {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-match");

    /** The participants of the most recent server, for the connection hooks; replaced, never cleared. */
    private static volatile FabricMatchParticipants current;

    private static boolean hooksRegistered;

    private final MinecraftServer server;
    private final Path file;

    /** One held participant: the mode they had, and the mode the match holds them in. */
    private record Held(GameType own, GameType match) {
    }

    private final Map<UUID, Held> held = new HashMap<>();

    /** Modes a previous server took and never gave back (it stopped mid-match): given back on the player's join. */
    private final Map<UUID, GameType> stranded = new HashMap<>();

    /**
     * @param server the server whose players take part
     * @param file where held game modes are kept across a crash
     */
    public FabricMatchParticipants(MinecraftServer server, Path file) {
        this.server = Objects.requireNonNull(server, "server");
        this.file = Objects.requireNonNull(file, "file");
        load();
        registerHooks();
        current = this;
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        Properties saved = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            saved.load(in);
        } catch (IOException | IllegalArgumentException unreadable) {
            LOGGER.error("could not read {}; no stranded game mode is given back this run", file, unreadable);
            return;
        }
        for (String key : saved.stringPropertyNames()) {
            try {
                stranded.put(UUID.fromString(key), GameType.byName(saved.getProperty(key), GameType.SURVIVAL));
            } catch (IllegalArgumentException malformed) {
                LOGGER.warn("{}: ignoring malformed entry {}", file, key);
            }
        }
        if (!stranded.isEmpty()) {
            LOGGER.warn("{} player(s) were held in a match when the server last stopped; each gets their own game"
                    + " mode back when they next join", stranded.size());
        }
    }

    private void save() {
        Properties out = new Properties();
        stranded.forEach((player, mode) -> out.setProperty(player.toString(), mode.getName()));
        held.forEach((player, mode) -> out.setProperty(player.toString(), mode.own().getName()));
        try {
            if (out.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            try (OutputStream stream = Files.newOutputStream(temporary)) {
                out.store(stream, "Voidcraft match participants' own game modes (Issue #313)");
            }
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            LOGGER.error("could not write {}; a crash now could leave a participant in their match game mode", file,
                    failed);
        }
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
        UUID id = player.getUUID();
        if (held.containsKey(id)) {
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(id);
                Held still = held.get(id);
                if (online != null && still != null) {
                    online.setGameMode(still.match());
                    online.sendSystemMessage(Component.literal("You are back in the match."));
                }
            });
            return;
        }
        GameType own = stranded.remove(id);
        if (own != null) {
            save();
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(id);
                if (online != null) {
                    online.setGameMode(own);
                    online.sendSystemMessage(Component.literal("The match you were in ended when the server stopped;"
                            + " your game mode is back to what it was."));
                    LOGGER.info("gave {} their game mode {} back after a match the server stopped in",
                            player.getGameProfile().getName(), own.getName());
                }
            });
        }
    }

    @Override
    public boolean online(UUID player) {
        return server.getPlayerList().getPlayer(player) != null;
    }

    @Override
    public String name(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        var cache = server.getProfileCache();
        return offlineName(cache == null ? Optional.empty() : cache.get(player));
    }

    static String offlineName(Optional<GameProfile> profile) {
        return profile.map(GameProfile::getName).filter(name -> !name.isBlank()).orElse("Crew member");
    }

    @Override
    public boolean sendResults(UUID player, dev.voidcraft.contract.match.MatchResultsProjection result) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        return online != null && MatchResultsSend.send(online, result);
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
        Held already = held.get(player);
        // A stranded mode from a crashed match is still the player's own; the mode they stand in now is not.
        GameType own = already != null ? already.own()
                : stranded.getOrDefault(player, online.gameMode.getGameModeForPlayer());
        online.setGameMode(match);
        held.put(player, new Held(own, match));
        stranded.remove(player);
        save();
        return Optional.of(own.getName());
    }

    @Override
    public boolean restoreGameMode(UUID player) {
        Held mode = held.remove(player);
        if (mode == null) {
            return true;
        }
        save();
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
