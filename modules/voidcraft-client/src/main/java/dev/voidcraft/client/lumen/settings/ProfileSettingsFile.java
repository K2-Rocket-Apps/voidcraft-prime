package dev.voidcraft.client.lumen.settings;

import dev.voidcraft.client.lumen.agent.Persona;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Which file holds a player's Lumen settings on this machine (Issue #526): {@code <directory>/<profile>.json}, keyed by
 * the Minecraft profile the game was started with, so the settings load at the title screen, before any world.
 *
 * <p><b>Migration.</b> Before Issue #526 the file was named after the player's in-world UUID, and written only once
 * they had joined a world. A profile with no file of its own yet starts from the newest such file, read and written
 * anew as its own ({@link #adopted}); the old file is left as it was. That carries a player's settings across the
 * change, and across a development client's fresh offline profile at every launch. But the newest file may be another
 * player's on a shared machine, so only what is harmless to share is carried: never their consent to send
 * conversations to a cloud provider, nor a cloud mode that would rely on it, nor their standing instructions, nor their
 * own endpoint's address. An API key is never in this file (it is in the operating system's credential store).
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
                new LumenSettingsStore(file).save(adopted(new LumenSettingsStore(newest).load()));
            }
        } catch (IOException unreadable) {
            // Nothing adopted: the profile starts from the defaults, which is what it had before.
        }
        return file;
    }

    /**
     * What a profile takes from settings it did not make: the cloud provider and model named, the local model and how
     * it runs, the voice, the persona's name, tone and form of address, and whether alerts are spoken and history kept;
     * not consent to any cloud provider (and so not the cloud mode, which falls back to the default), the standing
     * instructions, or a custom endpoint's address.
     *
     * @param other the settings found
     * @return the settings this profile starts from
     */
    static LumenSettings adopted(LumenSettings other) {
        Persona persona = other.persona();
        LumenSettings.Mode mode = other.mode() == LumenSettings.Mode.CLOUD ? LumenSettings.DEFAULTS.mode()
                : other.mode();
        return new LumenSettings(mode, other.cloud(), "", other.local(), Set.of(), other.voice(),
                new Persona(persona.name(), persona.tone(), persona.address(), ""), other.proactiveAlerts(),
                other.keepHistory());
    }
}
