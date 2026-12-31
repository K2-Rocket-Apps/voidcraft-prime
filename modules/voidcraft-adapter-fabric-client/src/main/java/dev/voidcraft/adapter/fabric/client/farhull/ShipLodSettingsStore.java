package dev.voidcraft.adapter.fabric.client.farhull;

import dev.voidcraft.client.farhull.ShipLodSettings;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps Issue #999's ship visual distance in {@code config/voidcraft-ship-lod.properties}: read once at start, written
 * when the player changes it. A file that cannot be read is the default; a write that fails keeps the setting for this
 * session and says so in the log.
 */
public final class ShipLodSettingsStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/far-hull");
    private static volatile ShipLodSettings current = ShipLodSettings.defaults();
    private static Path file;

    private ShipLodSettingsStore() {
    }

    /** @param configDirectory the game's config directory */
    public static void load(Path configDirectory) {
        file = configDirectory.resolve(ShipLodSettings.FILE);
        current = read(file);
    }

    static ShipLodSettings read(Path file) {
        if (!Files.isRegularFile(file)) {
            return ShipLodSettings.defaults();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
            return ShipLodSettings.parse(properties);
        } catch (IOException | IllegalArgumentException unreadable) {
            LOGGER.warn("{} is unreadable ({}); far ships are drawn to {} km", file, unreadable.getMessage(),
                    ShipLodSettings.DEFAULT_KM);
            return ShipLodSettings.defaults();
        }
    }

    /** @return the setting */
    public static ShipLodSettings get() {
        return current;
    }

    /** @param next the player's new setting */
    public static void set(ShipLodSettings next) {
        current = Objects.requireNonNull(next, "next");
        if (file != null) {
            try {
                write(file, next);
            } catch (IOException failure) {
                LOGGER.warn("could not save the ship visual distance to {}: {}", file, failure.getMessage());
            }
        }
    }

    static void write(Path file, ShipLodSettings settings) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            settings.toProperties().store(writer, "Voidcraft ship visual distance (Issue #999): 0, 4, 8, 16, 32 or 48");
        }
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AccessDeniedException | AtomicMoveNotSupportedException windows) {
            // Windows refuses an atomic replace while something holds the old file open; a plain replace is enough
            // for a one-line settings file.
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
