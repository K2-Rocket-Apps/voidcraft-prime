package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.io.IOException;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads and holds this client's {@link AccessibilityConfig}.
 *
 * <p>The console screens read {@link #get()} rather than a config file directly, so the settings
 * surface stays engine-agnostic and testable ({@link AccessibilityConfig}) while this class owns
 * the one Fabric-specific concern: where the file lives.
 */
public final class AccessibilityHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/client");
    private static final String FILE_NAME = "voidcraft-accessibility.json";

    private static volatile AccessibilityConfig current = AccessibilityConfig.defaults();

    private AccessibilityHolder() {
    }

    /** Loads settings from the Fabric config directory, or falls back to defaults. */
    public static void load() {
        current = AccessibilityConfig.load(configPath());
    }

    /**
     * The currently loaded settings.
     *
     * @return the settings
     */
    public static AccessibilityConfig get() {
        return current;
    }

    /**
     * Replaces and persists the settings.
     *
     * @param updated the new settings
     */
    public static void set(AccessibilityConfig updated) {
        current = updated;
        try {
            updated.save(configPath());
        } catch (IOException failed) {
            LOGGER.warn("could not save Voidcraft accessibility settings", failed);
        }
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }
}
