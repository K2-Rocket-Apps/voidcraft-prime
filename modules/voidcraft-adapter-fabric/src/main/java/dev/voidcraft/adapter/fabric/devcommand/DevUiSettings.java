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
    private static final Set<UUID> POPUP_DISABLED = new HashSet<>();
    private static Path loadedPath;
    private static volatile boolean clientPopupEnabled = true;

    private DevUiSettings() {
    }

    /** Installs connection sync and drops world-local preferences when that world stops. */
    public static void registerAll() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                sync(handler.getPlayer()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            POPUP_DISABLED.clear();
            loadedPath = null;
        });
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
        return !POPUP_DISABLED.contains(serverPlayer.getUUID());
    }

    /** Toggles this player's preference, saving it and sending the new setting to their client. */
    public static boolean togglePlacementPopup(ServerPlayer player) {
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
    }

    /** The current client-side copy of the placement preference. */
    public static boolean clientPlacementPopupEnabled() {
        return clientPopupEnabled;
    }

    /** Clears a previous server's setting before connecting to another server. */
    public static void resetClient() {
        clientPopupEnabled = true;
    }

    private static void sync(ServerPlayer player) {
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
        if (!Files.isRegularFile(path)) {
            return;
        }
        try {
            JsonElement parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                throw new IllegalArgumentException("expected a JSON object");
            }
            for (var entry : parsed.getAsJsonObject().entrySet()) {
                if (entry.getValue().isJsonPrimitive()
                        && entry.getValue().getAsJsonPrimitive().isBoolean()
                        && !entry.getValue().getAsBoolean()) {
                    try {
                        POPUP_DISABLED.add(UUID.fromString(entry.getKey()));
                    } catch (IllegalArgumentException invalidId) {
                        LOGGER.warn("ignoring invalid developer UI player id: {}", entry.getKey());
                    }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.warn("could not load Voidcraft developer UI preferences from {}", path, unreadable);
        }
    }

    private static void save() {
        if (loadedPath == null) {
            return;
        }
        JsonObject json = new JsonObject();
        for (UUID disabled : POPUP_DISABLED) {
            json.addProperty(disabled.toString(), false);
        }
        Path temporary = loadedPath.resolveSibling("dev-ui-settings.json.tmp");
        try {
            Files.createDirectories(loadedPath.getParent());
            Files.writeString(temporary, json.toString(), StandardCharsets.UTF_8);
            Files.move(temporary, loadedPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            LOGGER.warn("could not persist Voidcraft developer UI preferences", failure);
        }
    }
}
