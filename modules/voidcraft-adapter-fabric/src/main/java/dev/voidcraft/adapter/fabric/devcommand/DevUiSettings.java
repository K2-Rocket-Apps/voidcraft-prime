package dev.voidcraft.adapter.fabric.devcommand;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Per-player preference for the orientation chooser shown *before* placing directional blocks.
 * The server owns the preference and persists it in the world; the client gets its own copy so
 * both halves of Fabric's UseBlockCallback agree when the vanilla placement path should run.
 *
 * <p>The post-placement sneak/empty-hand orientation editor is intentionally unaffected.
 */
public final class DevUiSettings {

    public static final ResourceLocation SYNC = new ResourceLocation("voidcraft", "dev_ui_settings");
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/dev-ui");
    static final String DEV_COMMANDS_PROPERTY = "voidcraft.devCommands";
    private static final Set<UUID> POPUP_DISABLED = new HashSet<>();
    private static Path loadedPath;
    private static boolean developerCommands = Boolean.getBoolean(DEV_COMMANDS_PROPERTY);
    private static volatile boolean clientPopupEnabled = true;
    private static volatile long clientSyncVersion;

    private DevUiSettings() {
    }

    /** Installs connection sync and drops world-local preferences when that world stops. */
    public static void registerAll(boolean enabled) {
        developerCommands = enabled;
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                sync(handler.getPlayer()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            POPUP_DISABLED.clear();
            loadedPath = null;
        });
    }

    /** A production server without developer commands always uses normal placement behavior. */
    public static boolean developerCommandsEnabled() {
        return developerCommands;
    }

    /** The persisted preference only applies while developer commands are enabled. */
    static boolean popupEnabledFor(UUID player, Set<UUID> disabled, boolean developerCommandsEnabled) {
        return !developerCommandsEnabled || !disabled.contains(player);
    }

    /** Whether to intercept a block placement with the orientation chooser. */
    public static boolean placementPopupEnabled(Player player) {
        if (player.level().isClientSide()) {
            return clientPopupEnabled;
        }
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return true;
        }
        loadIfNeeded(serverPlayer.getServer());
        return popupEnabledFor(serverPlayer.getUUID(), POPUP_DISABLED, developerCommandsEnabled());
    }

    /** Toggles this player's preference, saving it and sending the new setting to their client. */
    public static boolean togglePlacementPopup(ServerPlayer player) {
        if (!developerCommandsEnabled() || !player.hasPermissions(4)) {
            sync(player);
            return placementPopupEnabled(player);
        }
        loadIfNeeded(player.getServer());
        UUID id = player.getUUID();
        boolean enabled;
        if (POPUP_DISABLED.remove(id)) {
            enabled = true;
        } else {
            POPUP_DISABLED.add(id);
            enabled = false;
        }
        save();
        sync(player);
        return enabled;
    }

    /** Client-side cached value, updated from the server and immediately after a settings click. */
    public static void setClientPopupEnabled(boolean enabled) {
        clientPopupEnabled = enabled;
        clientSyncVersion++;
    }

    /** Each authoritative server update advances this counter, including a rejected click. */
    public static long clientSyncVersion() {
        return clientSyncVersion;
    }

    /** The current client-side copy of the placement preference. */
    public static boolean clientPlacementPopupEnabled() {
        return clientPopupEnabled;
    }

    /** Clears a previous server's setting before connecting to another server. */
    public static void resetClient() {
        setClientPopupEnabled(true);
    }

    /** Send the authoritative effective state, including on rejected menu clicks. */
    public static void sync(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, SYNC)) {
            var buffer = PacketByteBufs.create();
            buffer.writeBoolean(placementPopupEnabled(player));
            ServerPlayNetworking.send(player, SYNC, buffer);
        }
    }

    private static void loadIfNeeded(MinecraftServer server) {
        Path path = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft").resolve("dev-ui-settings.json");
        if (path.equals(loadedPath)) {
            return;
        }
        POPUP_DISABLED.clear();
        loadedPath = path;
        try {
            POPUP_DISABLED.addAll(readDisabled(path));
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.warn("could not load Voidcraft developer UI preferences from {}", path, unreadable);
        }
    }

    private static void save() {
        if (loadedPath == null) {
            return;
        }
        try {
            writeDisabled(loadedPath, POPUP_DISABLED);
        } catch (IOException failure) {
            LOGGER.warn("could not persist Voidcraft developer UI preferences", failure);
        }
    }

    /** Read preferences from a world directory, used by the server and restart tests. */
    static Set<UUID> readDisabled(Path path) throws IOException {
        Set<UUID> disabled = new HashSet<>();
        if (!Files.isRegularFile(path)) {
            return disabled;
        }
        JsonElement parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("expected a JSON object");
        }
        for (var entry : parsed.getAsJsonObject().entrySet()) {
            if (entry.getValue().isJsonPrimitive()
                    && entry.getValue().getAsJsonPrimitive().isBoolean()
                    && !entry.getValue().getAsBoolean()) {
                try {
                    disabled.add(UUID.fromString(entry.getKey()));
                } catch (IllegalArgumentException invalidId) {
                    LOGGER.warn("ignoring invalid developer UI player id: {}", entry.getKey());
                }
            }
        }
        return disabled;
    }

    /** Persist a snapshot without mutating preferences until the next server restart. */
    static void writeDisabled(Path path, Set<UUID> disabled) throws IOException {
        JsonObject json = new JsonObject();
        for (UUID player : disabled) {
            json.addProperty(player.toString(), false);
        }
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        Files.createDirectories(path.getParent());
        Files.writeString(temporary, json.toString(), StandardCharsets.UTF_8);
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
    }
}
