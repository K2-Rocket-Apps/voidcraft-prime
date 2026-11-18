package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.client.audio.SoundSet;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The viewer's choice of sound set, kept in the Fabric config directory.
 *
 * <p>It is one word in its own file rather than a field of the accessibility settings: it is a taste, not an
 * accommodation, and a file that cannot be read is simply the recorded set.
 */
public final class SoundSetHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/client");
    private static final String FILE_NAME = "voidcraft-sound-set.txt";

    private static volatile SoundSet current = SoundSet.RECORDED;

    private SoundSetHolder() {
    }

    /** Loads the choice, or falls back to the recorded set. */
    public static void load() {
        current = read(configPath());
    }

    /**
     * The sound set in use.
     *
     * @return the viewer's choice
     */
    public static SoundSet get() {
        return current;
    }

    /**
     * Replaces and persists the choice.
     *
     * @param updated the new sound set
     */
    public static void set(SoundSet updated) {
        current = Objects.requireNonNull(updated, "updated");
        try {
            write(configPath(), updated);
        } catch (IOException failed) {
            LOGGER.warn("could not save the Voidcraft sound set", failed);
        }
    }

    static SoundSet read(Path path) {
        try {
            if (!Files.isRegularFile(path)) {
                return SoundSet.RECORDED;
            }
            return SoundSet.valueOf(Files.readString(path, StandardCharsets.UTF_8).trim().toUpperCase(Locale.ROOT));
        } catch (IOException | RuntimeException unreadable) {
            return SoundSet.RECORDED;
        }
    }

    static void write(Path path, SoundSet set) throws IOException {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, set.name().toLowerCase(Locale.ROOT) + "\n", StandardCharsets.UTF_8);
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }
}
