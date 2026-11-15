package dev.voidcraft.bootstrap.collision;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CollisionReportWriterTest {
    @TempDir Path directory;

    @Test
    void finishDrainsInOrderAndPublishesOnlyACompleteFile() throws Exception {
        Path destination = directory.resolve("case.jsonl");
        var writer = new CollisionReportWriter(destination);
        writer.offer("{\"type\":\"start\"}");
        writer.offer("{\"type\":\"end\"}");
        assertEquals(destination, writer.finish().get(10, TimeUnit.SECONDS));
        assertEquals(List.of("{\"type\":\"start\"}", "{\"type\":\"end\"}"), Files.readAllLines(destination));
        assertFalse(Files.exists(Path.of(destination + ".partial")));
        assertEquals(0, writer.dropped());
    }

    @Test
    void overflowNeverPublishesACompleteLookingReport() throws Exception {
        Path destination = directory.resolve("overflow.jsonl");
        var writer = new CollisionReportWriter(destination);
        for (int i = 0; i < 160001; i++) { writer.offer("{}"); }
        assertThrows(ExecutionException.class, () -> writer.finish().get(10, TimeUnit.SECONDS));
        assertTrue(writer.dropped() > 0);
        assertFalse(Files.exists(destination));
    }
}
