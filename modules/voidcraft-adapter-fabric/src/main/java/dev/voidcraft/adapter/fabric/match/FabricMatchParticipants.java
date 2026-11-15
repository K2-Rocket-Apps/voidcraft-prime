package dev.voidcraft.adapter.fabric.match;

import com.mojang.authlib.GameProfile;
import dev.voidcraft.application.match.KitItem;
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
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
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

    /** Issue #316: each held participant's kit; their own inventory is in {@link #inventories} meanwhile. */
    private final Map<UUID, java.util.List<KitItem>> kits = new HashMap<>();

    /** Where each held participant's own inventory is kept, one file each, until it is given back. */
    private final Path inventories;

    /**
     * Stored inventories a previous server left (it stopped mid-match): the only files trusted as a player's own when
     * this server finds one already there. A file this server could not delete is never mistaken for one.
     */
    private final java.util.Set<UUID> strandedInventories = new java.util.HashSet<>();

    /** The kit stacks a held participant carried when they left mid-match, given back as they were on their return. */
    private final Map<UUID, ListTag> kitOnLeave = new HashMap<>();

    /** Who was dead when their inventory was due back: given back on their respawn, never into a dead body. */
    private final java.util.Set<UUID> restoreOnRespawn = new java.util.HashSet<>();

    /** Who is told when a player respawns (the match runtime, to board them and issue the kit again aboard). */
    private final java.util.List<java.util.function.Consumer<UUID>> respawnListeners = new java.util.ArrayList<>();

    /**
     * @param server the server whose players take part
     * @param file where held game modes are kept across a crash; held inventories are kept beside it, in
     *     {@code held-inventories/}
     */
    public FabricMatchParticipants(MinecraftServer server, Path file) {
        this.server = Objects.requireNonNull(server, "server");
        this.file = Objects.requireNonNull(file, "file");
        this.inventories = file.resolveSibling("held-inventories");
        load();
        loadStrandedInventories();
        registerHooks();
        current = this;
    }

    private void loadStrandedInventories() {
        if (!Files.isDirectory(inventories)) {
            return;
        }
        try (java.util.stream.Stream<Path> files = Files.list(inventories)) {
            files.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".dat")).forEach(name -> {
                try {
                    strandedInventories.add(UUID.fromString(name.substring(0, name.length() - 4)));
                } catch (IllegalArgumentException malformed) {
                    LOGGER.warn("{}: ignoring {}", inventories, name);
                }
            });
        } catch (IOException unreadable) {
            LOGGER.error("could not list {}; no stored inventory is trusted this run", inventories, unreadable);
        }
        if (!strandedInventories.isEmpty()) {
            LOGGER.warn("{} player(s) had their inventory stored by a match when the server last stopped; each gets it"
                    + " back when they next join", strandedInventories.size());
        }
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
        // Issue #316: a match item is never hung in a frame or put on a stand, where it would outlive the match.
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                MatchItems.isMatchItem(player.getItemInHand(hand))
                        && (entity instanceof net.minecraft.world.entity.decoration.ItemFrame
                                || entity instanceof net.minecraft.world.entity.decoration.ArmorStand)
                        ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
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
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            FabricMatchParticipants participants = current;
            if (participants != null && participants.server == newPlayer.getServer()) {
                participants.respawned(newPlayer);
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
        if (kits.containsKey(player.getUUID())) {
            // Saved with their own inventory, never the kit; the stored copy stays for the kit's return, and the kit
            // as they carried it is kept to give back as it was (a reconnect never refills it).
            player.closeContainer();
            ListTag carried = new ListTag();
            player.getInventory().save(carried);
            kitOnLeave.put(player.getUUID(), carried);
            giveOwnBack(player, false);
            LOGGER.info("match participant {} left; their own inventory put back before they are saved",
                    player.getGameProfile().getName());
        }
    }

    /**
     * A respawned player: one whose inventory was due back while they were dead gets it now; a held participant is
     * reported to the match, which boards them and issues the kit again aboard (a death destroyed every match item they
     * carried, and they respawn wherever vanilla puts them, never somewhere a kit may be).
     */
    private void respawned(ServerPlayer player) {
        UUID id = player.getUUID();
        if (restoreOnRespawn.remove(id)) {
            giveOwnBack(player, true);
            return;
        }
        if (kits.containsKey(id)) {
            removeMatchItems(player.getInventory());
            for (java.util.function.Consumer<UUID> listener : respawnListeners) {
                try {
                    listener.accept(id);
                } catch (RuntimeException broken) {
                    LOGGER.error("a respawn listener threw for {}", player.getGameProfile().getName(), broken);
                }
            }
        }
    }

    @Override
    public void onRespawn(java.util.function.Consumer<UUID> listener) {
        respawnListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    private void joined(ServerPlayer player) {
        UUID id = player.getUUID();
        if (held.containsKey(id) || kits.containsKey(id)) {
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(id);
                if (online == null) {
                    return;
                }
                Held still = held.get(id);
                if (still != null) {
                    online.setGameMode(still.match());
                }
                ListTag kit = kitOnLeave.remove(id);
                if (kit != null && kits.containsKey(id) && online.isAlive()) {
                    online.closeContainer();
                    online.getInventory().clearContent();
                    online.getInventory().load(kit);
                    online.inventoryMenu.broadcastChanges();
                }
                online.sendSystemMessage(Component.literal("You are back in the match."));
            });
            return;
        }
        if (Files.isRegularFile(inventoryFile(id))) {
            server.execute(() -> {
                ServerPlayer online = server.getPlayerList().getPlayer(id);
                // A match that holds them again since they joined keeps the stored inventory for its own end.
                if (online != null && !kits.containsKey(id)) {
                    if (!online.isAlive()) {
                        // Into a dead body it would be lost on respawn; it is given back then instead.
                        restoreOnRespawn.add(id);
                        return;
                    }
                    giveOwnBack(online, true);
                    online.sendSystemMessage(Component.literal("Your own inventory is back from the match you were"
                            + " in when the server stopped."));
                    LOGGER.info("gave {} their stored inventory back after a match the server stopped in",
                            online.getGameProfile().getName());
                }
            });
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

    // ------------------------------------------------------------------ inventories and kits (Issue #316)

    @Override
    public boolean holdInventory(UUID player, java.util.List<KitItem> kit) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return false;
        }
        Path stored = inventoryFile(player);
        // The open screen's cursor and crafting grid go back into the inventory first, so they are stored with it.
        online.closeContainer();
        // A file already there is their own inventory only if it is this match's (they left and came back) or a
        // stopped server's; one this server failed to delete is not, and taking what they carry over it would lose it.
        boolean ours = kits.containsKey(player) || strandedInventories.contains(player);
        if (Files.isRegularFile(stored) && !ours) {
            LOGGER.error("{} already holds a stored inventory {} this server did not store; no kit, nothing taken",
                    player, stored);
            return false;
        }
        if (!kits.containsKey(player) && !Files.isRegularFile(stored)) {
            ListTag own = new ListTag();
            online.getInventory().save(own);
            CompoundTag root = new CompoundTag();
            root.put("Inventory", own);
            try {
                Files.createDirectories(stored.getParent());
                Path temporary = stored.resolveSibling(stored.getFileName() + ".tmp");
                NbtIo.writeCompressed(root, temporary.toFile());
                Files.move(temporary, stored, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException failed) {
                // Never take an inventory that could not be kept.
                LOGGER.error("could not store {}'s inventory in {}; they keep it and get no kit", player, stored,
                        failed);
                return false;
            }
        }
        strandedInventories.remove(player);
        kits.put(player, java.util.List.copyOf(kit));
        giveKit(online, kit);
        return true;
    }

    @Override
    public boolean issueKitItems(UUID player, java.util.List<KitItem> items) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null || !kits.containsKey(player)) {
            return false;
        }
        addKitItems(online, items);
        return true;
    }

    @Override
    public boolean restoreInventory(UUID player) {
        kits.remove(player);
        kitOnLeave.remove(player);
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            // They were given it back when they left; the file stays until they rejoin, in case that save was lost.
            strandedInventories.add(player);
            return false;
        }
        if (!online.isAlive()) {
            // A dead body's inventory is not copied to the respawned player: it is given back on the respawn.
            removeMatchItems(online.getInventory());
            restoreOnRespawn.add(player);
            return false;
        }
        giveOwnBack(online, true);
        return true;
    }

    /** Clears what a player carries and gives them a kit, every stack marked as a match item. */
    private static void giveKit(ServerPlayer player, java.util.List<KitItem> kit) {
        player.getInventory().clearContent();
        addKitItems(player, kit);
    }

    /** Adds kit stacks, each marked as a match item, to what a player carries. */
    private static void addKitItems(ServerPlayer player, java.util.List<KitItem> kit) {
        Inventory inventory = player.getInventory();
        for (KitItem item : kit) {
            ResourceLocation id = ResourceLocation.tryParse(item.id());
            Optional<Item> registered = id == null ? Optional.empty() : BuiltInRegistries.ITEM.getOptional(id);
            if (registered.isEmpty()) {
                LOGGER.warn("match kit item {} is not registered; left out of {}'s kit", item.id(),
                        player.getGameProfile().getName());
                continue;
            }
            inventory.add(MatchItems.mark(new ItemStack(registered.orElseThrow(), item.count())));
        }
        player.inventoryMenu.broadcastChanges();
    }

    /**
     * Puts back the inventory stored for a player, after clearing what they carry (every match item with it).
     *
     * @param player the player
     * @param forget whether the stored copy is deleted: true at the match's end, false when they leave mid-match and
     *     will be issued the kit again on their return
     */
    private void giveOwnBack(ServerPlayer player, boolean forget) {
        Path stored = inventoryFile(player.getUUID());
        if (!Files.isRegularFile(stored)) {
            // Nothing stored: they hold nothing of their own to give back, and no match item may stay.
            removeMatchItems(player.getInventory());
            return;
        }
        CompoundTag root;
        try {
            root = NbtIo.readCompressed(stored.toFile());
        } catch (IOException unreadable) {
            LOGGER.error("could not read {}'s stored inventory {}; kept for an operator, match items removed",
                    player.getGameProfile().getName(), stored, unreadable);
            removeMatchItems(player.getInventory());
            return;
        }
        // The cursor and crafting grid go back into the inventory first, so the clear below takes every match item.
        player.closeContainer();
        Inventory inventory = player.getInventory();
        inventory.clearContent();
        inventory.load(root.getList("Inventory", Tag.TAG_COMPOUND));
        player.inventoryMenu.broadcastChanges();
        strandedInventories.remove(player.getUUID());
        if (forget) {
            try {
                Files.deleteIfExists(stored);
            } catch (IOException failed) {
                LOGGER.error("could not delete {}; it is given back again on {}'s next join", stored,
                        player.getGameProfile().getName(), failed);
            }
        }
    }

    private static void removeMatchItems(Inventory inventory) {
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (MatchItems.isMatchItem(inventory.getItem(slot))) {
                inventory.setItem(slot, ItemStack.EMPTY);
            }
        }
    }

    private Path inventoryFile(UUID player) {
        return inventories.resolve(player + ".dat");
    }
}
