package dev.voidcraft.adapter.fabric.client.bugreport;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bugreport.BugRecording;
import dev.voidcraft.client.bugreport.RecordedEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CollisionBugReportExportTest {
    @TempDir Path directory;

    @Test
    void fullZipShowsCollisionBesideHelmAction() throws Exception {
        var recording = new BugRecording("collision-test", "NORMAL", 0);
        recording.add(new RecordedEvent(RecordedEvent.CLIENT, "button", 1, 50, -1, 1,
                Map.of("screen", "HelmScreen", "button", "10", "label", "Forward")));
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.collision_open", 2, 100, 42, 0,
                Map.of("episode", "ce-1-2", "ship_a", "7", "ship_b", "terrain", "joules", "0")));
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.collision_close", 3, 150, 43, 0,
                Map.of("episode", "ce-1-2", "ship_a", "7", "ship_b", "terrain", "joules", "0")));
        BugReportExporter.write(recording, BugReportExporter.Kind.FULL, directory);
        try (var zip = new ZipFile(directory.resolve("bug-report-collision-test.zip").toFile())) {
            String steps = new String(zip.getInputStream(zip.getEntry("steps.md")).readAllBytes(),
                    StandardCharsets.UTF_8);
            String json = new String(zip.getInputStream(zip.getEntry("recording.json")).readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(steps.indexOf("Forward") < steps.indexOf("ce-1-2"), steps);
            assertTrue(steps.contains("server tick 42"), steps);
            assertTrue(steps.contains("ship#7"), steps);
            assertTrue(json.contains("server.collision_open"));
            assertTrue(json.contains("server.collision_close"));
        }
    }
}
