package dev.voidcraft.client.lumen.settings;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Which file holds a player's Lumen settings on this machine (Issue #526): {@code <directory>/<profile>.json}, keyed by
 * the Minecraft profile the game was started with, so the settings load at the title screen, before any world.
 *
 * <p><b>Migration.</b> Before Issue #526 the file was named after the player's in-world UUID, and written only once
 * they had joined a world. A profile with no file of its own yet adopts the newest such file: copied, never moved,
 * so the old file is left as it was. That carries a player's settings across the change, and across a development
 * client's fresh offline profile at every launch. An API key is never in this file (it is in the operating system's
 * credential store), so nothing secret is copied.
 */
public final class ProfileSettingsFile {

    private static final Pattern SETTINGS_FILE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.json");

    private ProfileSettingsFile() {
    }

    /**
     * @param directory the settings directory, such as {@code config/voidcraft-lumen}
     * @param profile the Minecraft profile's UUID
     * @return the profile's settings file, after adopting the newest earlier one when it had none; it may not exist
     */
    public static Path locate(Path directory, UUID profile) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(profile, "profile");
        Path file = directory.resolve(profile + ".json");
        if (Files.isRegularFile(file) || !Files.isDirectory(directory)) {
            return file;
        }
        Path newest = null;
        FileTime newestTime = null;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
            for (Path each : files) {
                if (!SETTINGS_FILE.matcher(each.getFileName().toString()).matches() || !Files.isRegularFile(each)) {
                    continue;
                }
                FileTime modified = Files.getLastModifiedTime(each);
                if (newestTime == null || modified.compareTo(newestTime) > 0) {
                    newest = each;
                    newestTime = modified;
                }
            }
            if (newest != null) {
                Files.copy(newest, file);
            }
        } catch (IOException unreadable) {
            // Nothing adopted: the profile starts from the defaults, which is what it had before.
        }
        return file;
    }
}
