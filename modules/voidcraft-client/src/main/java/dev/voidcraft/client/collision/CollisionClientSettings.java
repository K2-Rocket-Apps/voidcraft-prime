package dev.voidcraft.client.collision;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Issue #684 (E2): the client's collision presentation settings, {@code config/voidcraft-collision-client.json}. Both
 * change only presentation; neither changes what happened. The accessibility switches (reduced motion, reduced shake,
 * the Voidcraft volume) still apply on top, and a crash's critical facts (a breach, where it struck) stay on the
 * alert board (E3) as text with every sound and shake off.
 *
 * @param volume the collision cues' volume, 0 (silent) to 1
 * @param shake the bridge shake's strength, 0 (off) to 1
 */
public record CollisionClientSettings(double volume, double shake) {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public CollisionClientSettings {
        if (!Double.isFinite(volume) || volume < 0.0 || volume > 1.0 || !Double.isFinite(shake) || shake < 0.0
                || shake > 1.0) {
            throw new IllegalArgumentException("collision volume and shake are each 0 to 1");
        }
    }

    /** @return full volume and full shake */
    public static CollisionClientSettings defaults() {
        return new CollisionClientSettings(1.0, 1.0);
    }

    /**
     * @param path the settings file
     * @return what it holds, or the defaults when it is absent, unreadable or out of range
     */
    public static CollisionClientSettings load(Path path) {
        Objects.requireNonNull(path, "path");
        if (!Files.isRegularFile(path)) {
            return defaults();
        }
        try {
            Stored stored = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), Stored.class);
            if (stored == null || stored.volume == null || stored.shake == null) {
                return defaults();
            }
            return new CollisionClientSettings(stored.volume, stored.shake);
        } catch (IOException | RuntimeException malformedOrUnreadable) {
            return defaults();
        }
    }

    /**
     * @param path the settings file
     * @throws IOException if it cannot be written
     */
    public void save(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Stored stored = new Stored();
        stored.volume = volume;
        stored.shake = shake;
        Files.writeString(path, GSON.toJson(stored), StandardCharsets.UTF_8);
    }

    /** The file's shape: boxed, so a missing field is told from a zero. */
    private static final class Stored {
        Double volume;
        Double shake;
    }
}
