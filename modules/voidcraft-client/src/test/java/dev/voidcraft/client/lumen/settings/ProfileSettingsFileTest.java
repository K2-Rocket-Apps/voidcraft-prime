package dev.voidcraft.client.lumen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.agent.Persona;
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

    private static Path store(Path directory, LumenSettings settings, long epochSecond) throws IOException {
        Path file = directory.resolve(UUID.randomUUID() + ".json");
        new LumenSettingsStore(file).save(settings);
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
    void aProfileWithNoFileAdoptsOnlyTheHarmlessChoicesOfTheNewestEarlierOne(@TempDir Path directory)
            throws IOException {
        Path older = store(directory, LumenSettings.DEFAULTS.withMode(LumenSettings.Mode.LOCAL), 100);
        LumenSettings theirs = LumenSettings.DEFAULTS
                .withCustomUrl("https://sam:hunter2@llm.example.org/v1")
                .withConsent(LumenSettings.CloudProvider.CUSTOM, true)
                .withConsent(LumenSettings.CloudProvider.GEMINI, true)
                .withMode(LumenSettings.Mode.CLOUD)
                .withPersona(new Persona("Iris", Persona.Tone.TERSE, "Commander", "Call me Sam. I live in Leeds."))
                .withVoice(LumenSettings.Voice.DEFAULTS.withSpeed(1.5))
                .withLocal(LumenSettings.DEFAULTS.local().withThreads(6))
                .withProactiveAlerts(false)
                .withKeepHistory(false);
        Path newer = store(directory, theirs, 200);
        String newerBefore = Files.readString(newer);
        write(directory, "notes.json", "{\"mode\":\"console_only\"}", 300);

        Path file = ProfileSettingsFile.locate(directory, PROFILE);
        LumenSettings adopted = new LumenSettingsStore(file).load();

        assertTrue(adopted.consented().isEmpty(), "another player's consent to a cloud provider is never carried");
        assertEquals(LumenSettings.DEFAULTS.mode(), adopted.mode(), "so neither is the cloud mode that relied on it");
        assertEquals("", adopted.persona().notes(), "nor their standing instructions");
        assertEquals("", adopted.customUrl(), "nor their own endpoint's address");
        assertEquals("Iris", adopted.persona().name());
        assertEquals(Persona.Tone.TERSE, adopted.persona().tone());
        assertEquals("Commander", adopted.persona().address());
        assertEquals(1.5, adopted.voice().speed());
        assertEquals(6, adopted.local().threads());
        assertFalse(adopted.proactiveAlerts());
        assertFalse(adopted.keepHistory());
        assertEquals(newerBefore, Files.readString(newer), "the earlier file is left as it was");
        assertTrue(Files.exists(older));
    }

    @Test
    void aLocalModeIsCarriedBecauseItSendsNothingAnywhere(@TempDir Path directory) throws IOException {
        store(directory, LumenSettings.DEFAULTS.withMode(LumenSettings.Mode.LOCAL), 100);
        Path file = ProfileSettingsFile.locate(directory, PROFILE);
        assertEquals(LumenSettings.Mode.LOCAL, new LumenSettingsStore(file).load().mode());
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
