package dev.voidcraft.client.lumen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileSettingsFileTest {

    private static final UUID PROFILE = UUID.fromString("2b8f1a40-5c33-4a0e-9b60-b6f3e2a1c901");

    private static Path write(Path directory, String name, String text, long epochSecond) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(file, FileTime.from(Instant.ofEpochSecond(epochSecond)));
        return file;
    }

    @Test
    void aProfileKeepsItsOwnFile(@TempDir Path directory) throws IOException {
        write(directory, PROFILE + ".json", "{\"mode\":\"cloud\"}", 100);
        write(directory, UUID.randomUUID() + ".json", "{\"mode\":\"local\"}", 200);
        Path file = ProfileSettingsFile.locate(directory, PROFILE);
        assertEquals(directory.resolve(PROFILE + ".json"), file);
        assertEquals("{\"mode\":\"cloud\"}", Files.readString(file));
    }

    @Test
    void aProfileWithNoFileAdoptsTheNewestEarlierOneByCopying(@TempDir Path directory) throws IOException {
        Path older = write(directory, UUID.randomUUID() + ".json", "{\"mode\":\"local\"}", 100);
        Path newer = write(directory, UUID.randomUUID() + ".json", "{\"mode\":\"cloud\"}", 200);
        write(directory, "notes.json", "{\"mode\":\"console_only\"}", 300);
        Path file = ProfileSettingsFile.locate(directory, PROFILE);
        assertEquals("{\"mode\":\"cloud\"}", Files.readString(file));
        assertTrue(Files.exists(newer), "the earlier file is copied, never moved");
        assertTrue(Files.exists(older));
        assertEquals(LumenSettings.Mode.CLOUD, new LumenSettingsStore(file).load().mode());
    }

    @Test
    void aFirstLaunchHasNothingToAdoptAndCreatesNothing(@TempDir Path directory) {
        Path missing = directory.resolve("voidcraft-lumen");
        Path file = ProfileSettingsFile.locate(missing, PROFILE);
        assertEquals(missing.resolve(PROFILE + ".json"), file);
        assertFalse(Files.exists(missing));
        assertEquals(LumenSettings.DEFAULTS, new LumenSettingsStore(file).load());
    }
}
